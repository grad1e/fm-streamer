package com.example.fmstreamer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fmstreamer.data.Person
import com.example.fmstreamer.data.Users
import com.example.fmstreamer.ui.components.AppIcons
import com.example.fmstreamer.ui.components.Hint
import com.example.fmstreamer.ui.components.Section
import com.example.fmstreamer.ui.theme.Calendar

/** A name and password to send to someone, shown once right after it's made. */
data class Credentials(val name: String, val password: String)

/** The Users page's work: adding or changing someone, its failure, and details to send. */
data class UsersAction(val busy: Boolean = false, val error: String? = null, val toSend: Credentials? = null)

/** What the Users page can do. */
class UserActions(
  val add: (name: String, password: String) -> Unit,
  val newPassword: (id: String, name: String, password: String) -> Unit,
  val remove: (id: String) -> Unit,
  val share: (text: String) -> Unit,
  val doneSending: () -> Unit,
  val setAddress: (String) -> Unit,
)

/** The text sent to a person: where the page is, their username and password. */
fun signInText(address: String, c: Credentials): String = buildString {
  appendLine("Radio")
  if (address.isNotBlank()) appendLine("https://$address/")
  appendLine("Username: ${c.name}")
  appendLine("Password: ${c.password}")
  append("Open the link, sign in once, and the phone stays signed in.")
}

/**
 * Who may listen from the internet. Laid out like the Stations page: one quiet row per person
 * (name, phones, when last seen, and the saffron tag while they listen); tap a row to give a new
 * password or remove them, in place. The details to send lead the page right after they're made,
 * since they're shown only once. [listeningNow]: names with an open stream from the internet.
 */
@Composable
fun UsersPage(
  people: List<Person>,
  address: String,
  action: UsersAction,
  now: Long,
  listeningNow: Set<String>,
  actions: UserActions,
  modifier: Modifier = Modifier,
) {
  Column(modifier) {
    action.toSend?.let { SendSection(it, address, actions) }
    PeopleSection(people, now, listeningNow, action, actions)
    Section("Your domain") { DomainField(address, actions.setAddress) }
  }
}

/** The details to send, right after adding someone or giving a new password: shown only now. */
@Composable
private fun SendSection(c: Credentials, address: String, actions: UserActions) {
  Section("Send to ${c.name}", badge = "Shown once") {
    SelectionContainer {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (address.isNotBlank()) {
          Detail("Link", "https://$address/")
        } else {
          Detail("Link", "No domain yet", problem = true)
        }
        Detail("Username", c.name)
        Detail("Password", c.password, large = true)
      }
    }
    Hint(
      if (address.isBlank()) {
        "Type your domain under Your domain first, or the details go without the link."
      } else {
        "The app doesn't keep the password to show again. If it's lost, give a new one."
      },
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
      Button(onClick = { actions.share(signInText(address, c)) }, modifier = Modifier.heightIn(min = 48.dp)) {
        Icon(AppIcons.Share, contentDescription = null, modifier = Modifier.size(18.dp))
        Text("Share", modifier = Modifier.padding(start = 8.dp))
      }
      TextButton(onClick = actions.doneSending, modifier = Modifier.padding(start = 8.dp)) { Text("Done") }
    }
  }
}

/** One labelled line of the details: label in a fixed column, the value beside it. */
@Composable
private fun Detail(label: String, value: String, large: Boolean = false, problem: Boolean = false) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(
      label,
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.width(88.dp),
    )
    Text(
      value,
      style = if (large) MaterialTheme.typography.titleLarge.copy(letterSpacing = 0.5.sp) else MaterialTheme.typography.bodyLarge,
      color = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    )
  }
}

@Composable
private fun PeopleSection(people: List<Person>, now: Long, listeningNow: Set<String>, action: UsersAction, actions: UserActions) {
  var open by rememberSaveable { mutableStateOf<String?>(null) }
  var adding by rememberSaveable { mutableStateOf(false) }
  var removing by rememberSaveable { mutableStateOf<String?>(null) }
  // A finished add or new password closes the form or row it came from.
  LaunchedEffect(action.toSend) {
    if (action.toSend != null) {
      adding = false
      open = null
    }
  }
  Section("People", badge = if (people.isEmpty()) null else "${people.size}") {
    if (people.isEmpty()) {
      Hint("Nobody yet. Until you add someone, the page is closed to the internet. On the home Wi-Fi it stays open.")
    }
    Column {
      people.forEach { p ->
        val listening = p.name in listeningNow
        if (open == p.id) {
          OpenPerson(
            p, now, listening, action,
            onClose = { open = null },
            onNewPassword = { pw -> actions.newPassword(p.id, p.name, pw) },
            onRemove = { removing = p.id },
          )
        } else {
          PersonRow(p, now, listening, onOpen = { open = p.id; adding = false })
        }
      }
      if (adding || people.isEmpty()) {
        AddForm(action, canCancel = people.isNotEmpty(), onAdd = actions.add, onCancel = { adding = false })
      } else {
        AddRow(onClick = { adding = true; open = null })
      }
    }
    if (people.isNotEmpty()) Hint("Each person signs in once on each phone. On the home Wi-Fi, nobody needs to.")
  }
  people.firstOrNull { it.id == removing }?.let { p ->
    AlertDialog(
      onDismissRequest = { removing = null },
      title = { Text("Remove ${p.name}?") },
      text = { Text("Their phones are signed out at once and stop playing if they're listening from outside home. The home Wi-Fi still works for them.") },
      confirmButton = {
        TextButton(onClick = { removing = null; open = null; actions.remove(p.id) }) {
          Text("Remove", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
    )
  }
}

/** Name, the saffron tag while they listen, and one line: their phones and when last seen. */
@Composable
private fun PersonHeader(p: Person, now: Long, listening: Boolean, modifier: Modifier = Modifier) {
  Row(modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(p.name, style = MaterialTheme.typography.bodyLarge)
      Text(summary(p, now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (listening) ListeningTag()
  }
}

@Composable
private fun PersonRow(p: Person, now: Long, listening: Boolean, onOpen: () -> Unit) {
  PersonHeader(p, now, listening, Modifier.clickable(onClickLabel = "New password or remove", role = Role.Button, onClick = onOpen))
}

/** "iPhone · Safari · 3 h ago", "2 phones · 26 h ago", or "Not signed in yet". */
private fun summary(p: Person, now: Long): String {
  val seen = p.lastSeen?.let { ago(now - it) }
  return when (p.phones.size) {
    0 -> "Not signed in yet"
    1 -> listOfNotNull(p.phones[0], seen).joinToString(" · ")
    else -> listOfNotNull("${p.phones.size} phones", seen).joinToString(" · ")
  }
}

/** The same tag the Listening page shows on a listen that's still going. */
@Composable
private fun ListeningTag() {
  Text(
    "Listening",
    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
    color = Calendar.colors.onSaffron,
    modifier = Modifier
      .padding(start = 12.dp)
      .background(Calendar.colors.saffron, RoundedCornerShape(4.dp))
      .padding(horizontal = 8.dp, vertical = 2.dp),
  )
}

/**
 * A person opened in place: every phone they're signed in on, then Remove / Close / New password.
 * New password swaps the buttons for a suggested password and Save, in the same place.
 */
@Composable
private fun OpenPerson(
  p: Person,
  now: Long,
  listening: Boolean,
  action: UsersAction,
  onClose: () -> Unit,
  onNewPassword: (String) -> Unit,
  onRemove: () -> Unit,
) {
  var changing by rememberSaveable(p.id) { mutableStateOf(false) }
  var password by rememberSaveable(p.id) { mutableStateOf(Users.suggestPassword()) }
  Column(Modifier.fillMaxWidth().semantics { stateDescription = "Open" }) {
    PersonHeader(p, now, listening, Modifier.clickable(onClickLabel = "Close", role = Role.Button, onClick = onClose))
    if (p.phones.size > 1) p.phones.forEach { Hint(it) }
    if (changing) {
      Text(
        "All of ${p.name}'s phones are signed out and need the new password.",
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
      )
      PasswordField(password, onChange = { password = it }, onDone = { if (password.length >= Users.MIN_PASSWORD) onNewPassword(password) })
      action.error?.let { Error(it) }
      Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { changing = false }) { Text("Cancel") }
        Button(
          onClick = { onNewPassword(password) },
          enabled = password.length >= Users.MIN_PASSWORD && !action.busy,
          modifier = Modifier.padding(start = 8.dp),
        ) { Text(if (action.busy) "Saving…" else "Save") }
      }
    } else {
      Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onRemove, enabled = !action.busy) { Text("Remove", color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onClose) { Text("Close") }
        Button(onClick = { changing = true }, enabled = !action.busy, modifier = Modifier.padding(start = 8.dp)) { Text("New password") }
      }
    }
  }
}

/** The last row of the list: opens the form for one more person. */
@Composable
private fun AddRow(onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(AppIcons.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
    Text("Add a person", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 12.dp))
  }
}

@Composable
private fun AddForm(action: UsersAction, canCancel: Boolean, onAdd: (String, String) -> Unit, onCancel: () -> Unit) {
  var name by rememberSaveable { mutableStateOf("") }
  var password by rememberSaveable { mutableStateOf(Users.suggestPassword()) }
  val ok = name.trim().isNotEmpty() && password.length >= Users.MIN_PASSWORD && !action.busy
  // Clear the form only once the person is added; a failed add keeps what was typed.
  LaunchedEffect(action.toSend) {
    if (action.toSend != null) {
      name = ""
      password = Users.suggestPassword()
    }
  }
  Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    OutlinedTextField(
      value = name,
      onValueChange = { name = it.take(Users.MAX_NAME) },
      label = { Text("Username") },
      singleLine = true,
      supportingText = { Text("What they type to sign in. Capitals don't matter.") },
      keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
      modifier = Modifier.fillMaxWidth(),
    )
    PasswordField(password, onChange = { password = it }, onDone = { if (ok) onAdd(name, password) })
    action.error?.let { Error(it) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Spacer(Modifier.weight(1f))
      if (canCancel) TextButton(onClick = onCancel) { Text("Cancel") }
      Button(onClick = { onAdd(name, password) }, enabled = ok, modifier = Modifier.padding(start = 8.dp)) {
        Text(if (action.busy) "Adding…" else "Add")
      }
    }
  }
}

/** A password in plain sight (the owner sends it on), with a fresh suggestion one tap away. */
@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, onDone: () -> Unit) {
  val ok = value.length >= Users.MIN_PASSWORD
  OutlinedTextField(
    value = value,
    onValueChange = { onChange(it.take(128)) },
    label = { Text("Password") },
    singleLine = true,
    isError = !ok,
    trailingIcon = {
      IconButton(onClick = { onChange(Users.suggestPassword()) }) { Icon(AppIcons.Refresh, contentDescription = "Suggest another password") }
    },
    supportingText = { Text(if (ok) "Easy to type on a phone, hard to guess." else "Use at least ${Users.MIN_PASSWORD} characters.") },
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
    keyboardActions = KeyboardActions(onDone = { onDone() }),
    modifier = Modifier.fillMaxWidth(),
  )
}

@Composable
private fun Error(text: String) {
  Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

/** "just now", "5 min ago", "3 h ago", "2 days ago". */
private fun ago(ms: Long): String {
  val min = ms.coerceAtLeast(0) / 60_000
  return when {
    min < 2 -> "just now"
    min < 60 -> "$min min ago"
    min < 48 * 60 -> "${min / 60} h ago"
    else -> "${min / (24 * 60)} days ago"
  }
}
