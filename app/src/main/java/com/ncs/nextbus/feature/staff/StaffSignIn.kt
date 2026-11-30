package com.ncs.nextbus.feature.staff

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ncs.nextbus.R
import com.ncs.nextbus.core.common.TimeSource
import com.ncs.nextbus.core.data.auth.AuthRepository
import com.ncs.nextbus.core.data.auth.SignInResult
import com.ncs.nextbus.core.designsystem.component.InlineBanner
import com.ncs.nextbus.core.designsystem.theme.Spacing
import com.ncs.nextbus.core.model.UserRole
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.ceil

sealed interface SignInError {
    data object MissingFields : SignInError
    data class Invalid(val attemptsLeft: Int) : SignInError
    data class LockedOut(val seconds: Int) : SignInError
    data object Disabled : SignInError
    data object Failed : SignInError
}

data class StaffSignInUiState(
    val staffId: String = "",
    val pin: String = "",
    val isSubmitting: Boolean = false,
    val error: SignInError? = null,
    /** Set once signed in; the screen navigates to that role's console. */
    val signedInRole: UserRole? = null,
)

@HiltViewModel
class StaffSignInViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val timeSource: TimeSource,
) : ViewModel() {
    private val _uiState = MutableStateFlow(StaffSignInUiState())
    val uiState: StateFlow<StaffSignInUiState> = _uiState.asStateFlow()

    fun onStaffIdChange(value: String) = _uiState.update {
        it.copy(staffId = value.filter(Char::isLetterOrDigit).take(MAX_ID_LENGTH).uppercase(), error = null)
    }

    fun onPinChange(value: String) = _uiState.update { it.copy(pin = value.filter(Char::isDigit).take(MAX_PIN_LENGTH), error = null) }

    fun submit() {
        val current = _uiState.value
        if (current.isSubmitting) return
        if (current.staffId.isBlank() || current.pin.isBlank()) {
            _uiState.update { it.copy(error = SignInError.MissingFields) }
            return
        }
        _uiState.update { it.copy(isSubmitting = true, error = null) }
        viewModelScope.launch {
            val result = runCatching { authRepository.signIn(current.staffId, current.pin) }.getOrNull()
            _uiState.update { state ->
                when (result) {
                    is SignInResult.Success -> state.copy(isSubmitting = false, pin = "", signedInRole = result.principal.role)
                    is SignInResult.InvalidCredentials -> state.copy(isSubmitting = false, pin = "", error = SignInError.Invalid(result.attemptsLeft))
                    is SignInResult.LockedOut -> state.copy(
                        isSubmitting = false,
                        pin = "",
                        error = SignInError.LockedOut(ceil((result.retryAtMillis - timeSource.nowMillis()) / 1000.0).toInt().coerceAtLeast(1)),
                    )
                    SignInResult.AccountDisabled -> state.copy(isSubmitting = false, pin = "", error = SignInError.Disabled)
                    null -> state.copy(isSubmitting = false, error = SignInError.Failed)
                }
            }
        }
    }

    companion object {
        const val MAX_ID_LENGTH = 8
        const val MAX_PIN_LENGTH = 8
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StaffSignInScreen(
    onBack: () -> Unit,
    onSignedIn: (UserRole) -> Unit,
    viewModel: StaffSignInViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state.signedInRole) { state.signedInRole?.let(onSignedIn) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.staff_sign_in_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        StaffSignInContent(
            state = state,
            onStaffIdChange = viewModel::onStaffIdChange,
            onPinChange = viewModel::onPinChange,
            onSubmit = viewModel::submit,
            modifier = Modifier.padding(padding),
        )
    }
}

/** Stateless sign-in form, also used by UI tests. */
@Composable
fun StaffSignInContent(
    state: StaffSignInUiState,
    onStaffIdChange: (String) -> Unit,
    onPinChange: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = Spacing.screenHorizontal, vertical = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Text(stringResource(R.string.staff_sign_in_intro), style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = state.staffId,
            onValueChange = onStaffIdChange,
            label = { Text(stringResource(R.string.staff_id_label)) },
            leadingIcon = { Icon(Icons.Outlined.Badge, contentDescription = null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Next),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("staff_id"),
        )
        OutlinedTextField(
            value = state.pin,
            onValueChange = onPinChange,
            label = { Text(stringResource(R.string.staff_pin_label)) },
            leadingIcon = { Icon(Icons.Outlined.Lock, contentDescription = null) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSubmit() }),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("staff_pin"),
        )
        state.error?.let { error ->
            InlineBanner(
                icon = Icons.Outlined.Lock,
                message = signInErrorText(error),
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
        Button(
            onClick = onSubmit,
            enabled = !state.isSubmitting,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("staff_sign_in"),
        ) {
            if (state.isSubmitting) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.padding(end = Spacing.sm).padding(2.dp))
            }
            Text(stringResource(R.string.staff_sign_in_action))
        }
        Text(
            stringResource(R.string.staff_sign_in_demo_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun signInErrorText(error: SignInError): String = when (error) {
    SignInError.MissingFields -> stringResource(R.string.staff_error_missing)
    is SignInError.Invalid -> pluralStringResource(R.plurals.staff_error_invalid, error.attemptsLeft, error.attemptsLeft)
    is SignInError.LockedOut -> pluralStringResource(R.plurals.staff_error_locked, error.seconds, error.seconds)
    SignInError.Disabled -> stringResource(R.string.staff_error_disabled)
    SignInError.Failed -> stringResource(R.string.staff_error_failed)
}
