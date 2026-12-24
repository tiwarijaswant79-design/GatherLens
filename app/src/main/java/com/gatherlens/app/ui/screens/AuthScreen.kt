package com.gatherlens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.gatherlens.app.AppContainer
import com.gatherlens.app.data.remote.normalizeBackendUrl
import com.gatherlens.app.ui.components.*
import com.gatherlens.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AuthScreen(container: AppContainer) {
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var needsBackend by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { needsBackend = container.settings.backendConfig() == null }

    fun submit() = scope.launch {
        busy = true
        error = null
        runCatching {
            if (needsBackend) {
                val clean = requireNotNull(normalizeBackendUrl(url)) { "Enter the https backend URL." }
                require(key.isNotBlank()) { "Enter the publishable key." }
                container.settings.saveBackend(clean, key)
                needsBackend = false
            }
            val backend = checkNotNull(container.backend()) { "Backend not configured." }
            if (creating) {
                backend.signUp(email.trim(), password, name.trim().ifBlank { "Guest" })
                container.settings.saveDisplayName(name)
            } else {
                backend.signIn(email.trim(), password)
            }
        }.onFailure { error = it.message ?: "Could not sign in." }
        busy = false
    }

    Scaffold(containerColor = Ink) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding()
                .verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Spacer(Modifier.height(32.dp))
            Box(Modifier.size(56.dp, 8.dp).background(Amber))
            Text("GatherLens", style = MaterialTheme.typography.displaySmall, color = TextHi)
            Text("One event, everyone\u2019s view of it.", style = MaterialTheme.typography.bodyLarge, color = TextLo)
            GatherLensCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (needsBackend) {
                        GatherLensTextField(value = url, onValueChange = { url = it }, label = "Backend URL")
                        GatherLensTextField(value = key, onValueChange = { key = it }, label = "Publishable key")
                    }
                    if (creating) GatherLensTextField(value = name, onValueChange = { name = it }, label = "Your name")
                    GatherLensTextField(value = email, onValueChange = { email = it }, label = "Email")
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password (8 characters or more)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    ErrorBanner(error)
                    PrimaryButton(
                        text = if (busy) "Please wait..." else if (creating) "Create account" else "Sign in",
                        onClick = { if (!busy) submit() }
                    )
                    TextButton(onClick = { creating = !creating; error = null }) {
                        Text(if (creating) "I already have an account" else "New here? Create an account", color = TextHi)
                    }
                }
            }
        }
    }
}

@Composable
fun AccountCard(container: AppContainer) {
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    GatherLensCard {
        Text("Signed in as ${container.session.email}", color = TextHi)
        Spacer(Modifier.height(10.dp))
        SecondaryButton(text = "Sign out", onClick = { confirm = true })
    }
    Spacer(Modifier.height(12.dp))
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Sign out?") },
        text = { Text("Events and photos still waiting to upload will be cleared from this phone.") },
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                scope.launch {
                    withContext(Dispatchers.IO) { container.database.clearAllTables() }
                    container.backend()?.signOut() ?: container.session.clear()
                }
            }) { Text("Sign out", color = Danger) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel", color = TextHi) } }
    )
}
