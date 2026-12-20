package com.tellybox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.tellybox.app.App
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(onLoggedIn: () -> Unit) {
    val repo = App.repo
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(repo.prefs.server) }
    var user by remember { mutableStateOf(repo.prefs.username) }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val status by repo.status.collectAsState()
    val firstField = remember { FocusRequester() }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Tellybox", style = MaterialTheme.typography.displaySmall, color = Accent)
            Text("Sign in with your Xtream Codes account", color = Dim)
            Spacer(Modifier.height(8.dp))
            TvTextField("Server URL", server, { server = it }, Modifier.focusRequester(firstField),
                placeholder = "http://provider.example:8080", keyboardType = KeyboardType.Uri)
            TvTextField("Username", user, { user = it })
            TvTextField("Password", pass, { pass = it }, password = true)
            Spacer(Modifier.height(4.dp))
            TvButton(if (busy) "Signing in…" else "Sign in", enabled = !busy) {
                busy = true
                error = null
                scope.launch {
                    try {
                        repo.login(server, user, pass)
                        repo.refreshPlaylist()
                        repo.refreshInBackground(force = true, playlist = false, epg = true)
                        onLoggedIn()
                    } catch (e: Exception) {
                        error = e.message ?: e.javaClass.simpleName
                        if (repo.prefs.lastPlaylistRefresh == 0L) repo.prefs.clearAll()
                    } finally {
                        busy = false
                    }
                }
            }
            if (busy) status?.let { Text(it, color = Dim) }
            error?.let { Text(it, color = ErrorRed) }
        }
    }
    LaunchedEffect(Unit) { runCatching { firstField.requestFocus() } }
}
