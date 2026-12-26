package ru.sodovaya.volty.presentation.nearby

import ru.sodovaya.volty.presentation.common.SectionTabs
import ru.sodovaya.volty.presentation.common.VehicleMark
import ru.sodovaya.volty.presentation.common.RideLandscape
import androidx.compose.foundation.layout.*
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import ru.sodovaya.volty.domain.social.*
import volty.composeapp.generated.resources.*

/** Account/friend shell around the server view. Root supplies conversation admission callbacks. */
@Composable
fun VoiceSpacesNearbyScreen(component: DefaultVoiceSpacesNearbyComponent,modifier: Modifier=Modifier) {
    val state by component.state.collectAsState()
    val servers by component.servers.collectAsState()
    val presenter = servers.presenter
    val workspace = presenter?.state?.collectAsState()?.value
    val showingProfile = state.session is SocialSession.Authenticated && state.section == NearbyShellSection.PROFILE
    val serverPage = workspace?.takeIf { state.section == NearbyShellSection.SERVERS }
    val title = when {
        showingProfile -> Res.string.nearby_profile_title
        serverPage?.section == ServerWorkspaceSection.CATALOG -> Res.string.nearby_servers_catalog
        serverPage?.section == ServerWorkspaceSection.CREATE -> Res.string.nearby_servers_create
        else -> Res.string.nearby_title
    }
    val profileDescription=stringResource(Res.string.nearby_profile_title)
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
            val serverCommandsBusy = serverPage?.section != ServerWorkspaceSection.MY_SERVERS &&
                (serverPage?.commands?.busy == true || serverPage?.channelDeletion?.busy == true)
            IconButton(onClick=component::back, enabled=!serverCommandsBusy) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack,contentDescription=stringResource(Res.string.nearby_back))
            }
            Text(stringResource(title),
                modifier=Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,maxLines=1,overflow=TextOverflow.Ellipsis)
            val account=state.session as? SocialSession.Authenticated
            if(account!=null) FilledTonalIconButton(onClick=component::openProfile,enabled=!state.busy,shape=CircleShape) {
                Text(account.displayName.trim().take(1).uppercase().ifEmpty { "•" },
                    modifier=Modifier.semantics {contentDescription=profileDescription},style=MaterialTheme.typography.titleSmall)
            }
        }
        if(state.session is SocialSession.Authenticated && !showingProfile) state.error?.let {
            Text(stringResource(it.shellMessage()),Modifier.padding(horizontal=16.dp),color=MaterialTheme.colorScheme.error)
        }
        if(state.busy && !showingProfile) LinearProgressIndicator(Modifier.fillMaxWidth())
        if(state.confirmingDeletion) AlertDialog(
            onDismissRequest=component::cancelDeleteAccount,
            title={Text(stringResource(Res.string.nearby_delete_account_title))},
            text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.nearby_delete_account_removed))
                Text(stringResource(Res.string.nearby_delete_account_kept))
                Text(stringResource(Res.string.nearby_delete_account_irreversible),color=MaterialTheme.colorScheme.error)
            }},
            confirmButton={TextButton(onClick=component::confirmDeleteAccount) {
                Text(stringResource(Res.string.nearby_delete_account_confirm),color=MaterialTheme.colorScheme.error)
            }},
            dismissButton={TextButton(onClick=component::cancelDeleteAccount) {Text(stringResource(Res.string.nearby_delete_account_cancel))}},
        )
        if(state.session !is SocialSession.Authenticated) {
            NearbyAuthForm(state,component,Modifier.weight(1f))
        } else if(showingProfile) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                NearbyProfileForm(state,component,Modifier.fillMaxSize())
                if(state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        } else {
            SectionTabs(
                left = stringResource(Res.string.nearby_shell_servers),
                right = stringResource(Res.string.nearby_friends_tab),
                rightSelected = state.section == NearbyShellSection.FRIENDS,
                onLeft = component::openServers, onRight = component::openFriends,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
            Crossfade(state.section, modifier=Modifier.weight(1f), animationSpec=tween(220), label="nearbyPage") { section ->
                if(section == NearbyShellSection.FRIENDS) {
                    NearbyFriendsView(state,component,Modifier.fillMaxSize())
                } else {
                    when {
                        presenter!=null && workspace!=null -> ServerWorkspaceScreen(workspace,presenter,Modifier.fillMaxSize())
                        servers.failed -> Column(Modifier.padding(16.dp)) {
                            Text(stringResource(Res.string.nearby_shell_unavailable))
                            Button(onClick=component::retryServers) {Text(stringResource(Res.string.nearby_retry))}
                        }
                        else -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun NearbyProfileForm(state: VoiceSpacesNearbyState,component: DefaultVoiceSpacesNearbyComponent,modifier: Modifier) {
    val name = state.profile.displayName
    var editor by remember { mutableStateOf(TextFieldValue(name, TextRange(name.length))) }
    LaunchedEffect(state.profile.saved, name) {
        if (state.profile.saved && editor.text != name) editor = TextFieldValue(name, TextRange(name.length))
    }
    LazyColumn(modifier.fillMaxWidth().imePadding(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        item(key="profile-name") {
            OutlinedTextField(
                value = editor,
                onValueChange = { value ->
                    if (value.text.length <= 80) {
                        val changed = value.text != editor.text
                        editor = value
                        if (changed) component.setProfileName(value.text)
                    }
                },
                modifier = Modifier.widthIn(max=520.dp).fillMaxWidth(),
                label = { Text(stringResource(Res.string.nearby_name)) },
                singleLine = true,
                enabled = !state.busy,
            )
        }
        item(key="profile-save") {Button(onClick=component::submitProfile,enabled=!state.busy) {
            Text(stringResource(Res.string.nearby_profile_save))
        }}
        item(key="profile-feedback") {
            val error = state.error
            Text(
                text = when {
                    error != null -> stringResource(error.shellMessage())
                    state.profile.saved -> stringResource(Res.string.nearby_shell_profile_saved)
                    else -> ""
                },
                minLines = 1,
                color = if(error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item(key="profile-notifications") {NearbyCallNotificationSettings(Modifier.widthIn(max=520.dp).fillMaxWidth())}
        item(key="profile-logout") {TextButton(onClick=component::logout,enabled=!state.busy) {
            Text(stringResource(Res.string.nearby_logout),color=MaterialTheme.colorScheme.error)
        }}
        item(key="profile-delete") {TextButton(onClick=component::requestDeleteAccount,enabled=!state.busy) {
            Text(stringResource(Res.string.nearby_delete_account),color=MaterialTheme.colorScheme.error)
        }}
    }
}

@Composable
private fun NearbyWelcome() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().height(132.dp).clip(RoundedCornerShape(24.dp))) {
            RideLandscape(Modifier.matchParentSize(), together = true)
            Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                VehicleMark("ebike", Modifier.size(104.dp))
                VehicleMark("unicycle", Modifier.size(88.dp).padding(bottom = 6.dp))
            }
            Surface(Modifier.align(Alignment.TopCenter).padding(top = 10.dp), shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer) {
                Icon(Icons.Default.GraphicEq, null, Modifier.padding(horizontal = 18.dp, vertical = 5.dp).size(24.dp))
            }
        }
        Text(stringResource(Res.string.nearby_welcome), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(stringResource(Res.string.nearby_shell_description), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NearbyAuthForm(state: VoiceSpacesNearbyState,component: DefaultVoiceSpacesNearbyComponent,modifier: Modifier) {
    val enabled=!state.busy && state.session!=SocialSession.Authenticating
    // Keep the IME's selection/composition synchronously. The component's combined
    // StateFlow is an asynchronous text echo, not the editor's source of truth.
    // Form-scoped state survives login/register changes; leaving authentication discards it.
    var email by remember(component) {mutableStateOf(TextFieldValue(state.auth.email,TextRange(state.auth.email.length)))}
    var password by remember(component) {mutableStateOf(TextFieldValue(state.auth.password,TextRange(state.auth.password.length)))}
    var displayName by remember(component) {mutableStateOf(TextFieldValue(state.auth.displayName,TextRange(state.auth.displayName.length)))}
    var passwordVisible by remember(component, state.auth.mode) { mutableStateOf(false) }
    val passwordFocus = remember { FocusRequester() }
    val nameFocus = remember { FocusRequester() }
    // Keep every field composed so keyboard focus can advance even on a short screen.
    Column(modifier.fillMaxWidth().imePadding().navigationBarsPadding()
        .verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.widthIn(max = 520.dp)) { NearbyWelcome() }
        SectionTabs(
                left = stringResource(Res.string.nearby_login_tab),
                right = stringResource(Res.string.nearby_register),
                rightSelected = state.auth.mode == NearbyAuthMode.REGISTER,
                onLeft = { component.setAuthMode(NearbyAuthMode.LOGIN) },
                onRight = { component.setAuthMode(NearbyAuthMode.REGISTER) },
                modifier = Modifier.widthIn(max = 520.dp), enabled = enabled
        )
        OutlinedTextField(email,{value -> if(enabled && value.text.length<=254) {
            val changed=value.text!=email.text; email=value; if(changed) component.setEmail(value.text)
        }},Modifier.widthIn(max=520.dp).fillMaxWidth(), shape=RoundedCornerShape(16.dp),
            label={Text(stringResource(Res.string.nearby_auth_email))},placeholder={Text("name@example.com")},
            supportingText=if (state.auth.mode == NearbyAuthMode.LOGIN) {
                { Text(stringResource(Res.string.nearby_auth_email_hint)) }
            } else null,
            isError=state.error==NearbyShellError.INVALID_RECOVERY_EMAIL,
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Email, imeAction=ImeAction.Next),
            keyboardActions=KeyboardActions(onNext={ passwordFocus.requestFocus() }),singleLine=true,enabled=enabled)
        OutlinedTextField(password,{value -> if(enabled && value.text.length<=128) {
            val changed=value.text!=password.text; password=value; if(changed) component.setPassword(value.text)
        }},Modifier.widthIn(max=520.dp).fillMaxWidth().focusRequester(passwordFocus), shape=RoundedCornerShape(16.dp),
            label={Text(stringResource(Res.string.nearby_password))},
            visualTransformation=if(passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon={IconButton(onClick={passwordVisible = !passwordVisible}, enabled=enabled) {
                Icon(if(passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription=stringResource(if(passwordVisible) Res.string.nearby_password_hide else Res.string.nearby_password_show))
            }},
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,
                imeAction=if(state.auth.mode==NearbyAuthMode.REGISTER) ImeAction.Next else ImeAction.Done),
            keyboardActions=if(state.auth.mode==NearbyAuthMode.REGISTER)
                KeyboardActions(onNext={ nameFocus.requestFocus() }) else KeyboardActions(),
            singleLine=true,enabled=enabled)
        if(state.auth.mode==NearbyAuthMode.REGISTER) {
            Text(stringResource(Res.string.nearby_password_hint))
            OutlinedTextField(displayName,{value -> if(enabled && value.text.length<=80) {
                val changed=value.text!=displayName.text; displayName=value; if(changed) component.setDisplayName(value.text)
            }},Modifier.widthIn(max=520.dp).fillMaxWidth().focusRequester(nameFocus), shape=RoundedCornerShape(16.dp),
                label={Text(stringResource(Res.string.nearby_name))},
                keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done),singleLine=true,enabled=enabled)
        }
        state.error?.let {error ->Text(stringResource(when {
            error==NearbyShellError.INVALID_FORM && state.auth.mode==NearbyAuthMode.LOGIN -> Res.string.nearby_auth_login_invalid
            error==NearbyShellError.CONFLICT && state.auth.mode==NearbyAuthMode.REGISTER -> Res.string.nearby_auth_email_taken
            else -> error.shellMessage()
        }),color=MaterialTheme.colorScheme.error)}
        Button(onClick=component::submitAuth,enabled=enabled,modifier=Modifier.widthIn(max=520.dp).fillMaxWidth().heightIn(min=48.dp),shape=RoundedCornerShape(16.dp)) {
            Text(stringResource(if(state.auth.mode==NearbyAuthMode.LOGIN) Res.string.nearby_login else Res.string.nearby_register))
        }
        if(state.auth.mode==NearbyAuthMode.LOGIN) TextButton(onClick=component::requestRecovery,enabled=enabled) {
            Text(stringResource(Res.string.nearby_recovery))
        }
        if(state.auth.recoveryRequested) Text(stringResource(Res.string.nearby_shell_recovery_requested))
        if(state.session==SocialSession.Authenticating) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

internal fun NearbyShellError.shellMessage(): StringResource = when(this) {
    NearbyShellError.INVALID_FORM -> Res.string.nearby_shell_invalid_form
    NearbyShellError.INVALID_RECOVERY_EMAIL -> Res.string.nearby_recovery_email_invalid
    NearbyShellError.INVALID_CREDENTIALS -> Res.string.nearby_auth_invalid_credentials
    NearbyShellError.UNAUTHORIZED -> Res.string.nearby_servers_auth_required
    NearbyShellError.FORBIDDEN -> Res.string.nearby_servers_access_denied
    NearbyShellError.CONFLICT -> Res.string.nearby_shell_conflict
    NearbyShellError.RATE_LIMITED -> Res.string.nearby_shell_rate_limited
    NearbyShellError.UNAVAILABLE -> Res.string.nearby_shell_unavailable
    NearbyShellError.DELETE_OFFLINE -> Res.string.nearby_delete_account_offline
    NearbyShellError.DELETE_FAILED -> Res.string.nearby_delete_account_failed
}
