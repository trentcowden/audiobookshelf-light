package com.trentcowden.kol.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextField
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import com.trentcowden.kol.AppInit
import com.trentcowden.kol.api.AbsApi
import com.trentcowden.kol.api.AbsException
import com.trentcowden.kol.api.SingleSignOnOnlyException
import com.trentcowden.kol.api.UnencryptedServerException
import com.trentcowden.kol.storage.AuthStore
import com.trentcowden.kol.storage.LastSignIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LoginUiState(
    val server: String = "",
    /** Sign in with an API key instead of a username and password (single sign-on servers). */
    val useApiKey: Boolean = false,
    val username: String = "",
    val password: String = "",
    val apiKey: String = "",
    val busy: Boolean = false,
    val error: String? = null,
)

class LoginViewModel(last: LastSignIn?) : LightViewModel<Boolean>() {
    private val _ui = MutableStateFlow(
        LoginUiState(
            server = last?.serverUrl.orEmpty(),
            useApiKey = last?.usedApiKey == true,
            username = last?.username?.takeIf { last.usedApiKey != true }.orEmpty(),
        ),
    )
    val ui = _ui.asStateFlow()

    fun setServer(value: String) = _ui.update { it.copy(server = value.trim(), error = null) }
    fun setUsername(value: String) = _ui.update { it.copy(username = value.trim(), error = null) }
    fun setPassword(value: String) = _ui.update { it.copy(password = value, error = null) }
    fun setApiKey(value: String) = _ui.update { it.copy(apiKey = value.trim(), error = null) }
    fun toggleMethod() = _ui.update { it.copy(useApiKey = !it.useApiKey, error = null) }

    /**
     * Logs in; calls [onSuccess] on the main thread once the sign-in is saved, or
     * [onUnencrypted] with the server's http:// address if the user has to agree to that first.
     */
    fun logIn(onUnencrypted: (String) -> Unit, onSuccess: () -> Unit) {
        val state = _ui.value
        if (state.busy) return
        val missing = when {
            state.server.isBlank() -> "Enter your server address."
            state.useApiKey && state.apiKey.isBlank() -> "Enter your API key."
            !state.useApiKey && state.username.isBlank() -> "Enter your username."
            else -> null
        }
        if (missing != null) {
            _ui.update { it.copy(error = missing) }
            return
        }
        _ui.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (state.useApiKey) {
                        AbsApi.loginWithApiKey(state.server, state.apiKey)
                    } else {
                        AbsApi.login(state.server, state.username, state.password)
                    }
                }
            }
            result.fold(
                onSuccess = { auth ->
                    withContext(Dispatchers.IO) { AuthStore.save(auth) }
                    // Don't keep secrets around once they've done their job.
                    _ui.update { it.copy(busy = false, password = "", apiKey = "") }
                    onSuccess()
                },
                onFailure = { e ->
                    if (e is UnencryptedServerException) {
                        _ui.update { it.copy(busy = false) }
                        onUnencrypted(e.serverUrl)
                        return@launch
                    }
                    val message = (e as? AbsException)?.message ?: "Login failed: ${e.message}"
                    // Password sign-in is off on this server: offer the API key fields.
                    val switchToKey = e is SingleSignOnOnlyException
                    _ui.update { it.copy(busy = false, error = message, useApiKey = it.useApiKey || switchToKey) }
                },
            )
        }
    }
}

/** Server and username/password (or API key), then LOG IN. Returns true once signed in. */
class LoginScreen(sealedActivity: SealedLightActivity) :
    AbsScreen<Boolean, LoginViewModel>(sealedActivity) {

    override val viewModelClass = LoginViewModel::class.java

    override fun createViewModel(): LoginViewModel {
        AppInit.init(lightContext.filesDir)
        return LoginViewModel(AuthStore.lastSignIn)
    }

    @Composable
    override fun ScreenContent() {
        val ui by viewModel.ui.collectAsState()
        AbsScreenScaffold {
            BackTopBar(title = "Audiobookshelf", onBack = { goBack(false) })
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 1f.gridUnitsAsDp()),
            ) {
                // Fields are locked while connecting, so a login that finishes
                // never lands while an editor is on top.
                Field("Server:", ui.server, "audiobooks.example.com") {
                    if (!ui.busy) editLine("Server", ui.server, onDone = viewModel::setServer)
                }
                if (ui.useApiKey) {
                    Field("API key:", maskKey(ui.apiKey), "from Settings → API Keys") {
                        // Keys are long: keep what was typed so it can be continued.
                        if (!ui.busy) editLine("API key", ui.apiKey, secret = true, onDone = viewModel::setApiKey)
                    }
                } else {
                    Field("Username:", ui.username, "username") {
                        if (!ui.busy) editLine("Username", ui.username, onDone = viewModel::setUsername)
                    }
                    Field("Password:", "•".repeat(ui.password.length), "password") {
                        // Dots don't show where a typo is, so start over instead.
                        if (!ui.busy) editLine("Password", "", secret = true, onDone = viewModel::setPassword)
                    }
                }
                LightText(
                    text = if (ui.useApiKey) "Use a username and password instead" else "Use an API key instead",
                    variant = LightTextVariant.Detail,
                    underline = true,
                    modifier = Modifier.lightClickable { if (!ui.busy) viewModel.toggleMethod() },
                )
                val status = if (ui.busy) "Connecting…" else ui.error
                if (status != null) {
                    LightText(
                        text = status,
                        variant = LightTextVariant.Detail,
                        modifier = Modifier.padding(top = 1f.gridUnitsAsDp()),
                    )
                }
            }
            LightBottomBar(
                items = listOf(
                    null,
                    LightBarButton.Text(text = "LOG IN", onClick = ::logIn),
                    null,
                ),
            )
        }
    }

    private fun logIn() {
        viewModel.logIn(onUnencrypted = ::askAboutUnencrypted, onSuccess = { finishIfOnTop() })
    }

    /** Nothing secret has been sent yet. Agreeing puts http:// in the address, so it's only asked once. */
    private fun askAboutUnencrypted(serverUrl: String) {
        if (!onTop) return // left the screen while connecting; LOG IN asks again
        val secret = if (viewModel.ui.value.useApiKey) "API key" else "password"
        navigateTo(screenFactory = {
            ConfirmScreen(
                it,
                "This server's connection isn't encrypted. Others on the network could see your $secret. Log in anyway?",
            )
        }) { confirmed ->
            if (confirmed) {
                viewModel.setServer(serverUrl)
                logIn()
            }
        }
    }

    private var onTop = false
    private var pendingSuccess = false

    override fun willShow() {
        super.willShow()
        onTop = true
        if (pendingSuccess) {
            pendingSuccess = false
            goBack(true)
        }
    }

    override fun willHide() {
        super.willHide()
        onTop = false
    }

    /** Close with success — now if we're the top screen, otherwise when we're shown again. */
    private fun finishIfOnTop() {
        if (onTop) goBack(true) else pendingSuccess = true
    }

    @Composable
    private fun Field(label: String, value: String, placeholder: String, onClick: () -> Unit) {
        Box(modifier = Modifier.padding(bottom = 1.5f.gridUnitsAsDp())) {
            LightTextField(
                label = label,
                value = value,
                placeholder = placeholder,
                onClick = onClick,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** "••••••3f9a": enough to recognise a key without showing it. */
private fun maskKey(key: String): String =
    if (key.length <= 4) "•".repeat(key.length) else "••••••" + key.takeLast(4)
