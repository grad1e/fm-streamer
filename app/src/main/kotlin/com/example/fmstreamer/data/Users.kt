package com.example.fmstreamer.data

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** One person who may listen from the internet, as the app screen shows them: no secrets. */
data class Person(
  val id: String,
  val name: String,
  val created: Long,
  /** The phones signed in, such as "iPhone · Safari". */
  val phones: List<String>,
  /** When one of their phones last opened the page; null if none is signed in. */
  val lastSeen: Long?,
)

/** A request from a signed-in phone: whose, and which sign-in ([session]). */
data class SignedIn(val userId: String, val name: String, val session: String)

/** A sign-in that worked: who, and the token the phone keeps in its cookie. */
class NewSession(val who: SignedIn, val token: String)

/**
 * The people who may listen from the internet, with their passwords and the phones signed in.
 *
 * - **Passwords are never stored:** only a PBKDF2-HMAC-SHA256 hash with its own random salt.
 *   Hashing takes a moment on this phone, so it runs one at a time off the request threads.
 * - **A phone keeps a random session token** in its cookie, never the password. Only the token's
 *   SHA-256 is stored, so the file alone can't sign anyone in.
 * - A new password or removing the person signs out all their phones at once, which also ends
 *   their streams (they watch [sessions]).
 *
 * Kept in `files/users.json`, written atomically. Never log passwords, tokens or what someone typed.
 */
class Users(context: Context, private val log: EventLog) {
  private class Session(val id: String, val created: Long, var lastSeen: Long, val device: String)

  private class Account(
    val id: String,
    val name: String,
    val created: Long,
    val salt: ByteArray,
    val hash: ByteArray,
    val iterations: Int,
    val sessions: MutableList<Session> = mutableListOf(),
  )

  private val file = File(context.filesDir, "users.json")
  private val random = SecureRandom()
  private val hashing = Mutex()
  private val accounts: MutableList<Account> = load()

  private val _people = MutableStateFlow(people())

  /** Everyone, oldest first. */
  val people: StateFlow<List<Person>> = _people.asStateFlow()

  private val _sessions = MutableStateFlow(sessionIds())

  /** The ids of every sign-in that still works. A stream ends when its own leaves the set. */
  val sessions: StateFlow<Set<String>> = _sessions.asStateFlow()

  /** Adds a person. Returns why not, or null when added. */
  suspend fun add(name: String, password: String): String? {
    val clean = name.trim()
    problem(clean, password)?.let { return it }
    if (taken(clean)) return "The username $clean is taken."
    val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
    val hash = derive(password, salt, ITERATIONS)
    synchronized(this) {
      if (taken(clean)) return "The username $clean is taken."
      accounts += Account(newId(), clean, System.currentTimeMillis(), salt, hash, ITERATIONS)
      changed()
    }
    log.add("Added $clean, who can now sign in to the page")
    return null
  }

  /** Gives [id] a new password and signs out all their phones. Returns why not, or null when done. */
  suspend fun setPassword(id: String, password: String): String? {
    if (password.length < MIN_PASSWORD) return "Use at least $MIN_PASSWORD characters."
    val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
    val hash = derive(password, salt, ITERATIONS)
    val name = synchronized(this) {
      val i = accounts.indexOfFirst { it.id == id }
      if (i < 0) return "That person was removed."
      val old = accounts[i]
      accounts[i] = Account(old.id, old.name, old.created, salt, hash, ITERATIONS)
      changed()
      old.name
    }
    log.add("New password for $name; their phones must sign in again")
    return null
  }

  /** Removes [id] and signs out all their phones. */
  fun remove(id: String) {
    val name = synchronized(this) {
      val a = accounts.firstOrNull { it.id == id } ?: return
      accounts.remove(a)
      changed()
      a.name
    }
    log.add("Removed $name; their phones can't listen from the internet any more")
  }

  /**
   * Checks a name and password. Null when they don't match. An unknown name is hashed like a
   * known one, so the answer takes as long either way and doesn't say which part was wrong.
   */
  suspend fun signIn(name: String, password: String, device: String): NewSession? {
    if (name.length > MAX_NAME || password.length > MAX_PASSWORD) return null
    val account = synchronized(this) { find(name.trim()) }
    val salt = account?.salt ?: DUMMY_SALT
    val hash = derive(password, salt, account?.iterations ?: ITERATIONS)
    if (account == null || !MessageDigest.isEqual(hash, account.hash)) return null
    val token = token()
    val now = System.currentTimeMillis()
    val session = Session(sha256(token), now, now, device.take(MAX_DEVICE))
    synchronized(this) {
      // still the same person with the same password (not removed or reset meanwhile)
      val current = accounts.firstOrNull { it.id == account.id }?.takeIf { it.hash.contentEquals(account.hash) } ?: return null
      current.sessions += session
      while (current.sessions.size > MAX_SESSIONS) current.sessions.remove(current.sessions.minBy { it.lastSeen })
      changed()
    }
    log.add("${account.name} signed in on ${session.device}")
    return NewSession(SignedIn(account.id, account.name, session.id), token)
  }

  /** Who a cookie's token belongs to, or null if it signs no one in (any more). */
  @Synchronized fun check(token: String): SignedIn? {
    if (token.isEmpty() || token.length > MAX_TOKEN) return null
    val id = sha256(token)
    for (a in accounts) {
      val s = a.sessions.firstOrNull { MessageDigest.isEqual(it.id.toByteArray(), id.toByteArray()) } ?: continue
      if (System.currentTimeMillis() - s.lastSeen > SESSION_MS) {
        a.sessions.remove(s)
        changed()
        return null
      }
      return SignedIn(a.id, a.name, s.id)
    }
    return null
  }

  /** The phone opened the page: note when, at most once an hour so the file isn't written all the time. */
  @Synchronized fun seen(session: String) {
    val s = accounts.firstNotNullOfOrNull { a -> a.sessions.firstOrNull { it.id == session } } ?: return
    val now = System.currentTimeMillis()
    if (now - s.lastSeen < SEEN_EVERY_MS) return
    s.lastSeen = now
    changed()
  }

  private fun problem(name: String, password: String): String? = when {
    name.isEmpty() -> "Type a username."
    name.length > MAX_NAME -> "Use a username of up to $MAX_NAME letters."
    password.length < MIN_PASSWORD -> "Use at least $MIN_PASSWORD characters."
    password.length > MAX_PASSWORD -> "Use at most $MAX_PASSWORD characters."
    else -> null
  }

  @Synchronized private fun taken(name: String) = find(name) != null

  private fun find(name: String): Account? {
    val key = name.lowercase(Locale.ROOT)
    return accounts.firstOrNull { it.name.lowercase(Locale.ROOT) == key }
  }

  /** One hash at a time, off the request threads: guessers can't load every core and make the sound stutter. */
  private suspend fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray = hashing.withLock {
    withContext(Dispatchers.Default) {
      val spec = PBEKeySpec(password.toCharArray(), salt, iterations, HASH_BITS)
      try {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
      } finally {
        spec.clearPassword()
      }
    }
  }

  private fun token(): String = encode(ByteArray(TOKEN_BYTES).also(random::nextBytes))

  private fun newId(): String = encode(ByteArray(ID_BYTES).also(random::nextBytes))

  /** Call while holding the lock, after any change: saves the file and tells the screen and streams. */
  private fun changed() {
    save()
    _people.value = people()
    _sessions.value = sessionIds()
  }

  private fun people() = accounts.map { a ->
    Person(a.id, a.name, a.created, a.sessions.sortedByDescending { it.lastSeen }.map { it.device }, a.sessions.maxOfOrNull { it.lastSeen })
  }

  private fun sessionIds() = accounts.flatMap { a -> a.sessions.map { it.id } }.toSet()

  private fun save() {
    val json = JSONObject().put("users", JSONArray().apply {
      accounts.forEach { a ->
        put(
          JSONObject()
            .put("id", a.id).put("name", a.name).put("created", a.created)
            .put("salt", encode(a.salt)).put("hash", encode(a.hash)).put("iterations", a.iterations)
            .put("sessions", JSONArray().apply {
              a.sessions.forEach { s ->
                put(JSONObject().put("id", s.id).put("created", s.created).put("lastSeen", s.lastSeen).put("device", s.device))
              }
            }),
        )
      }
    })
    val atomic = AtomicFile(file)
    var out: FileOutputStream? = null
    try {
      out = atomic.startWrite()
      out.write(json.toString().toByteArray())
      atomic.finishWrite(out)
    } catch (e: IOException) {
      out?.let(atomic::failWrite)
      log.add("couldn't save the people list: ${e.message}")
    }
  }

  private fun load(): MutableList<Account> {
    if (!file.exists()) return mutableListOf()
    return try {
      val users = JSONObject(String(AtomicFile(file).readFully())).getJSONArray("users")
      val cutoff = System.currentTimeMillis() - SESSION_MS
      MutableList(users.length()) { i ->
        val u = users.getJSONObject(i)
        val sessions = u.optJSONArray("sessions") ?: JSONArray()
        Account(
          u.getString("id"), u.getString("name"), u.getLong("created"),
          decode(u.getString("salt")), decode(u.getString("hash")), u.getInt("iterations"),
          MutableList(sessions.length()) { j ->
            val s = sessions.getJSONObject(j)
            Session(s.getString("id"), s.getLong("created"), s.getLong("lastSeen"), s.optString("device"))
          }.filterTo(mutableListOf()) { it.lastSeen >= cutoff },
        )
      }
    } catch (e: Exception) {
      log.add("couldn't read the people list: ${e.message}")
      mutableListOf()
    }
  }

  companion object {
    const val MIN_PASSWORD = 8
    const val MAX_NAME = 30
    private const val MAX_PASSWORD = 128
    private const val MAX_DEVICE = 60
    private const val MAX_TOKEN = 100
    /** Phones signed in per person; the one unused longest is signed out to make room. */
    private const val MAX_SESSIONS = 10
    /** A phone that doesn't open the page for this long is signed out (the cookie runs out then too). */
    const val SESSION_MS = 400L * 24 * 60 * 60 * 1000
    private const val SEEN_EVERY_MS = 60 * 60 * 1000L
    /** PBKDF2 rounds: slow enough to make guessing from a stolen file costly, quick enough for one sign-in. */
    private const val ITERATIONS = 100_000
    private const val HASH_BITS = 256
    private const val SALT_BYTES = 16
    private const val TOKEN_BYTES = 32
    private const val ID_BYTES = 9
    private val DUMMY_SALT = ByteArray(SALT_BYTES)

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    private fun decode(text: String): ByteArray = Base64.decode(text, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    private fun sha256(text: String) = encode(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

    /**
     * A password that is easy to type on a phone and hard to guess: three short words and two
     * digits, such as "mango-river-lamp-42" (about 30 random bits). With sign-in tries limited,
     * guessing it would take centuries.
     */
    fun suggestPassword(): String {
      val random = SecureRandom()
      val words = List(3) { WORDS[random.nextInt(WORDS.size)] }
      return words.joinToString("-") + "-" + (10 + random.nextInt(90))
    }

    private val WORDS = """
      apple arrow aunt baby bag ball band bank barn basket bath beach bean bear bed bee bell belt bench
      bird blue boat book boot bowl box bread brick bridge brush bucket bus butter cake camel camp candle
      cap car card carpet cart cat chair chalk cheese cherry chess chin city clock cloud coat coconut coin
      comb cook corn cotton cow crab crow cup curry daisy desk dog doll door dove drum duck eagle earth egg
      elbow engine fan farm feather fence field fig film finger fire fish flag flower flute fog forest fork
      fox frog garden gate gift glass glove goat gold grape grass guitar hammer hand hat hill honey horse
      house ice ink island jam jar jelly jug kettle key king kite knee lake lamp leaf lemon letter lily
      lion lock mango map market melon milk mint moon mouse music nest net night nose nut ocean olive
      onion orange owl paint palm pan paper park parrot pea peach pear pen pencil pepper piano pillow
      pine plate plum pond pot puppy queen quilt rabbit rain rice ring river road robin rock roof rope
      rose sail salt sand saree school sea seed shell ship shirt shoe silver sky snow soap sock spoon
      star stone storm sugar sun swan table tea tiger toast tomato tooth towel tower train tree truck
      tulip turtle umbrella van vase violin wagon wall watch water wave wheel window wing wolf wool yak
      zebra
    """.trim().split(Regex("\\s+")).distinct()
  }
}
