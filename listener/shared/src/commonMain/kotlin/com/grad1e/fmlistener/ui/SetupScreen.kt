package com.grad1e.fmlistener.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.grad1e.fmlistener.data.SetupState
import com.grad1e.fmlistener.data.SetupStep

/** First run: the radio's address, then a username and password if it asks for them. */
@Composable
fun SetupScreen(
  state: SetupState,
  address: String?,
  onAddress: (String) -> Unit,
  onSignIn: (String, String) -> Unit,
  onChangeAddress: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Column(Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
      Text("FM STREAMER", style = cond(17, spacing = 0.14f, color = Board.muted))
      Flaps("88.0", 64.dp, Modifier.padding(vertical = 20.dp).align(Alignment.CenterHorizontally))
      when (state.step) {
        SetupStep.Address -> AddressStep(state, onAddress)
        SetupStep.SignIn -> SignInStep(state, address, onSignIn, onChangeAddress)
      }
      state.error?.let {
        Text(it, style = body(16, Board.bad), modifier = Modifier.padding(top = 14.dp).semantics { liveRegion = LiveRegionMode.Polite })
      }
    }
  }
}

@Composable
private fun AddressStep(state: SetupState, onAddress: (String) -> Unit) {
  var typed by rememberSaveable { mutableStateOf("") }
  Text("Listen to the radio", style = cond(32))
  Text(
    "Type the radio's address. The person who runs it can tell you.",
    style = body(),
    modifier = Modifier.padding(top = 6.dp, bottom = 18.dp),
  )
  Field(
    typed, { typed = it }, "Radio address",
    KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
    KeyboardActions(onGo = { onAddress(typed) }),
    placeholder = "radio.example.com",
  )
  Primary("Continue", state.busy) { onAddress(typed) }
}

@Composable
private fun SignInStep(state: SetupState, address: String?, onSignIn: (String, String) -> Unit, onChangeAddress: () -> Unit) {
  var name by rememberSaveable { mutableStateOf("") }
  // Not saveable: the password never goes into saved state.
  var password by remember { mutableStateOf("") }
  Text("Sign in", style = cond(32))
  Text(
    "Use the username and password you were given.",
    style = body(),
    modifier = Modifier.padding(top = 6.dp, bottom = 18.dp),
  )
  Field(
    name, { name = it }, "Username",
    KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
  )
  Field(
    password, { password = it }, "Password",
    KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
    KeyboardActions(onGo = { onSignIn(name, password) }),
    secret = true,
  )
  Primary("Sign in", state.busy) { onSignIn(name, password) }
  TextButton(onClick = onChangeAddress, modifier = Modifier.padding(top = 8.dp)) {
    Text("Not ${address?.substringAfter("://") ?: "this radio"}? Change address", style = body(15, Board.brand))
  }
}

@Composable
private fun Field(
  value: String,
  onValue: (String) -> Unit,
  label: String,
  keyboard: KeyboardOptions,
  actions: KeyboardActions = KeyboardActions.Default,
  placeholder: String? = null,
  secret: Boolean = false,
) {
  OutlinedTextField(
    value = value,
    onValueChange = onValue,
    label = { Text(label) },
    placeholder = placeholder?.let { { Text(it, color = Board.dim) } },
    singleLine = true,
    keyboardOptions = keyboard,
    keyboardActions = actions,
    visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
    textStyle = body(18, Board.ink),
    colors = OutlinedTextFieldDefaults.colors(
      focusedBorderColor = Board.brand,
      unfocusedBorderColor = Board.rule,
      focusedLabelColor = Board.brand,
      unfocusedLabelColor = Board.muted,
      cursorColor = Board.brand,
    ),
    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
  )
}

@Composable
private fun Primary(label: String, busy: Boolean, onClick: () -> Unit) {
  Button(
    onClick = onClick,
    enabled = !busy,
    shape = RoundedCornerShape(10.dp),
    colors = ButtonDefaults.buttonColors(containerColor = Board.brand, contentColor = Board.brandInk),
    modifier = Modifier.fillMaxWidth().height(56.dp).padding(top = 4.dp),
  ) {
    if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = Board.brandInk, strokeWidth = 2.5.dp)
    else Text(label.uppercase(), style = cond(20, color = Board.brandInk))
  }
}
