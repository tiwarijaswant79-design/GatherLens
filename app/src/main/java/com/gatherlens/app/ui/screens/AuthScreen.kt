package com.gatherlens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.gatherlens.app.AppContainer
import com.gatherlens.app.ui.components.*
import com.gatherlens.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The only first screen for ordinary people: name, email and password.
 * The backend URL/publishable key are build-time configuration and are never
 * requested from guests here. New app accounts are guest accounts.
 */
@Composable
fun AuthScreen(container: AppContainer) {
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() = scope.launch {
        if (busy) return@launch
        busy = true
        error = null
        runCatching {
            val cleanEmail = email.trim()
            require(cleanEmail.isNotBlank()) { "Enter your email." }
            require(password.isNotBlank()) { "Enter your password." }
            val backend = container.backend()
                ?: throw IllegalStateException(
                    "GatherLens isn't connected to its server in this build. Please install the latest version of the app."
                )
            if (creating) {
                val cleanName = name.trim()
                require(cleanName.isNotEmpty()) { "Enter your name." }
                require(password.length >= 8) { "Use a password with at least 8 characters." }
                container.settings.saveDisplayName(cleanName)
                backend.signUp(cleanEmail, password, cleanName)
            } else {
                backend.signIn(cleanEmail, password)
            }
        }.onFailure { error = it.message ?: "Could not sign in. Please try again." }
        busy = false
    }

    Scaffold(containerColor = Ink) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding()
                .verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Spacer(Modifier.height(28.dp))
            Box(Modifier.size(56.dp, 8.dp).background(Amber))
            Text("GatherLens", style = MaterialTheme.typography.displaySmall, color = TextHi)
            Text(
                "Join events. Take photos. See the shared gallery.",
                style = MaterialTheme.typography.bodyLarge,
                color = TextLo
            )
            Spacer(Modifier.height(4.dp))
            GatherLensCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        if (creating) "Create your account" else "Welcome back",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = TextHi
                    )
                    Text(
                        if (creating) {
                            "Just your name, email and a password. It only takes a moment."
                        } else {
                            "Sign in to join your events and see their galleries."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextLo
                    )
                    if (creating) {
                        GatherLensTextField(value = name, onValueChange = { name = it }, label = "Your name")
                    }
                    GatherLensTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = "Email",
                        keyboardType = KeyboardType.Email
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(if (creating) "Password (8 characters or more)" else "Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    ErrorBanner(error)
                    PrimaryButton(
                        text = when {
                            busy -> "Please wait..."
                            creating -> "Create my account"
                            else -> "Sign in"
                        },
                        onClick = { if (!busy) submit() }
                    )
                    TextButton(
                        onClick = { creating = !creating; error = null },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (creating) "I already have an account" else "New here? Create an account",
                            color = TextHi
                        )
                    }
                }
            }
            Text(
                "Hosting an event? Create a host account on the GatherLens website.",
                style = MaterialTheme.typography.bodySmall,
                color = TextLo,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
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
