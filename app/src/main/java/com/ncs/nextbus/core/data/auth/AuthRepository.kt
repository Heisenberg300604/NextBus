package com.ncs.nextbus.core.data.auth

import com.ncs.nextbus.core.common.TimeSource
import com.ncs.nextbus.core.data.ops.OperationsStore
import com.ncs.nextbus.core.data.repository.AppModeRepository
import com.ncs.nextbus.core.model.AuditAction
import com.ncs.nextbus.core.model.AuditEntry
import com.ncs.nextbus.core.model.OpError
import com.ncs.nextbus.core.model.OpResult
import com.ncs.nextbus.core.model.Permission
import com.ncs.nextbus.core.model.Principal
import com.ncs.nextbus.core.model.RolePolicy
import com.ncs.nextbus.core.model.UserRole
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

sealed interface SignInResult {
    data class Success(val principal: Principal.Staff) : SignInResult
    data class InvalidCredentials(val attemptsLeft: Int) : SignInResult
    data class LockedOut(val retryAtMillis: Long) : SignInResult
    data object AccountDisabled : SignInResult
}

/**
 * Staff authentication and authorisation. Passengers never sign in. Every privileged operation calls
 * [authorize], which re-checks the session expiry, that the account still exists and is active, and
 * that its role grants the permission, so hiding a button is never the only protection.
 */
interface AuthRepository {
    val principal: Flow<Principal>
    suspend fun currentPrincipal(): Principal
    suspend fun signIn(staffId: String, pin: String): SignInResult
    suspend fun signOut()
    suspend fun authorize(permission: Permission): OpResult<Principal.Staff>
}

/** Writes audit records stamped with the current data mode. */
@Singleton
class AuditLogger @Inject constructor(
    private val store: OperationsStore,
    private val appModeRepository: AppModeRepository,
    private val timeSource: TimeSource,
) {
    suspend fun log(
        actorId: String,
        actorRole: UserRole,
        action: AuditAction,
        targetType: String,
        targetId: String,
        details: String = "",
    ) {
        store.insertAudit(
            AuditEntry(
                id = 0,
                mode = appModeRepository.current().dataMode,
                actorId = actorId,
                actorRole = actorRole,
                action = action,
                targetType = targetType,
                targetId = targetId,
                details = details.take(MAX_DETAILS),
                timestampMillis = timeSource.nowMillis(),
            ),
        )
    }

    private companion object {
        const val MAX_DETAILS = 300
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class LocalAuthRepository @Inject constructor(
    private val store: OperationsStore,
    private val sessionStore: SessionStore,
    private val auditLogger: AuditLogger,
    private val timeSource: TimeSource,
) : AuthRepository {
    private val session = MutableStateFlow<Session?>(null)
    private val loadMutex = Mutex()

    @Volatile
    private var loaded = false

    private val failures = ConcurrentHashMap<String, Failures>()

    private data class Failures(val count: Int, val lockedUntilMillis: Long)

    private suspend fun ensureLoaded() {
        if (loaded) return
        loadMutex.withLock {
            if (!loaded) {
                session.value = sessionStore.read()
                loaded = true
            }
        }
    }

    override val principal: Flow<Principal> = flow {
        ensureLoaded()
        emitAll(session)
    }.flatMapLatest { current ->
        if (current == null) {
            flowOf<Principal>(Principal.Passenger)
        } else {
            flow<Principal> {
                val remaining = current.expiresAtMillis - timeSource.nowMillis()
                if (remaining > 0) {
                    emit(current.toPrincipal())
                    delay(remaining)
                }
                expire(current)
                emit(Principal.Passenger)
            }
        }
    }.distinctUntilChanged()

    override suspend fun currentPrincipal(): Principal {
        ensureLoaded()
        val current = session.value ?: return Principal.Passenger
        if (current.isExpired(timeSource.nowMillis())) {
            expire(current)
            return Principal.Passenger
        }
        return current.toPrincipal()
    }

    override suspend fun signIn(staffId: String, pin: String): SignInResult {
        ensureLoaded()
        val id = staffId.trim().uppercase(Locale.ROOT).take(MAX_ID_LENGTH)
        val now = timeSource.nowMillis()

        val previous = failures[id]
        if (previous != null && previous.lockedUntilMillis > now) return SignInResult.LockedOut(previous.lockedUntilMillis)

        val credentials = if (id.matches(ID_PATTERN)) store.credentials(id) else null
        val pinWellFormed = pin.length in PIN_LENGTH && pin.all(Char::isDigit)
        val valid = credentials != null && pinWellFormed &&
            PinHasher.verify(pin, credentials.pinSalt, credentials.pinHash)

        if (!valid) {
            val count = (previous?.count ?: 0) + 1
            val locked = count >= MAX_FAILED_ATTEMPTS
            failures[id] = Failures(if (locked) 0 else count, if (locked) now + LOCKOUT_MILLIS else 0)
            auditLogger.log(
                actorId = if (credentials != null) id else UNKNOWN_ACTOR,
                actorRole = credentials?.account?.role ?: UserRole.PASSENGER,
                action = AuditAction.SIGN_IN_FAILED,
                targetType = "session",
                targetId = if (credentials != null) id else UNKNOWN_ACTOR,
                details = if (locked) "locked out" else "",
            )
            return if (locked) SignInResult.LockedOut(now + LOCKOUT_MILLIS) else SignInResult.InvalidCredentials(MAX_FAILED_ATTEMPTS - count)
        }
        checkNotNull(credentials)
        if (!credentials.account.active) return SignInResult.AccountDisabled

        failures.remove(id)
        val newSession = Session(
            accountId = credentials.account.id,
            role = credentials.account.role,
            displayName = credentials.account.displayName,
            token = PinHasher.newToken(),
            issuedAtMillis = now,
            expiresAtMillis = now + SESSION_TTL_MILLIS,
        )
        sessionStore.write(newSession)
        session.value = newSession
        auditLogger.log(newSession.accountId, newSession.role, AuditAction.SIGN_IN, "session", newSession.accountId)
        return SignInResult.Success(newSession.toPrincipal())
    }

    override suspend fun signOut() {
        ensureLoaded()
        val current = session.value ?: return
        sessionStore.clear()
        session.value = null
        auditLogger.log(current.accountId, current.role, AuditAction.SIGN_OUT, "session", current.accountId)
    }

    override suspend fun authorize(permission: Permission): OpResult<Principal.Staff> {
        ensureLoaded()
        val current = session.value ?: return OpResult.Failed(OpError.NOT_SIGNED_IN)
        if (current.isExpired(timeSource.nowMillis())) {
            expire(current)
            return OpResult.Failed(OpError.SESSION_EXPIRED)
        }
        val account = store.staff(current.accountId) ?: run {
            expire(current)
            return OpResult.Failed(OpError.NOT_SIGNED_IN)
        }
        if (!account.active) return OpResult.Failed(OpError.ACCOUNT_DISABLED)
        // The stored role is authoritative: a session can never carry more rights than the account has now.
        if (account.role != current.role || !RolePolicy.allows(account.role, permission)) {
            return OpResult.Failed(OpError.FORBIDDEN)
        }
        return OpResult.Ok(current.toPrincipal())
    }

    private suspend fun expire(expired: Session) {
        if (session.compareAndSet(expired, null)) sessionStore.clear()
    }

    private fun Session.toPrincipal() = Principal.Staff(accountId, displayName, role, expiresAtMillis)

    companion object {
        const val SESSION_TTL_MILLIS = 12 * 60 * 60 * 1000L
        const val MAX_FAILED_ATTEMPTS = 5
        const val LOCKOUT_MILLIS = 60_000L
        private const val MAX_ID_LENGTH = 16
        private const val UNKNOWN_ACTOR = "unknown"
        private val PIN_LENGTH = 4..8
        private val ID_PATTERN = Regex("[A-Z]{1,3}[0-9]{2,5}")
    }
}
