package com.ncs.nextbus.core.data.ops

import com.ncs.nextbus.core.data.auth.LocalAuthRepository
import com.ncs.nextbus.core.data.auth.PinHasher
import com.ncs.nextbus.core.data.auth.SignInResult
import com.ncs.nextbus.core.model.AuditAction
import com.ncs.nextbus.core.model.OpError
import com.ncs.nextbus.core.model.OpResult
import com.ncs.nextbus.core.model.Permission
import com.ncs.nextbus.core.model.Principal
import com.ncs.nextbus.core.model.RolePolicy
import com.ncs.nextbus.core.model.UserRole
import com.ncs.nextbus.testing.OperationsHarness
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthRepositoryTest {
    private val h = OperationsHarness()

    @Test
    fun `pins are salted and verified without storing the pin`() {
        val salt1 = PinHasher.newSalt()
        val salt2 = PinHasher.newSalt()
        val hash = PinHasher.hash("2468", salt1)
        assertNotEquals(hash, PinHasher.hash("2468", salt2))
        assertFalse(hash.contains("2468"))
        assertTrue(PinHasher.verify("2468", salt1, hash))
        assertFalse(PinHasher.verify("2469", salt1, hash))
    }

    @Test
    fun `roles grant only their own permissions`() {
        assertTrue(RolePolicy.permissionsOf(UserRole.PASSENGER).isEmpty())
        assertTrue(RolePolicy.allows(UserRole.DRIVER, Permission.REPORT_DELAY))
        assertFalse(RolePolicy.allows(UserRole.DRIVER, Permission.PUBLISH_ALERT))
        assertTrue(RolePolicy.allows(UserRole.CONTROL_ROOM, Permission.SUSPEND_ROUTE))
        assertFalse(RolePolicy.allows(UserRole.CONTROL_ROOM, Permission.START_SERVICE_RUN))
        assertTrue(RolePolicy.permissionsOf(UserRole.DRIVER).intersect(RolePolicy.permissionsOf(UserRole.CONTROL_ROOM)).isEmpty())
    }

    @Test
    fun `passengers are anonymous and cannot do privileged work`() = runTest {
        assertEquals(Principal.Passenger, h.auth.currentPrincipal())
        assertEquals(OpResult.Failed(OpError.NOT_SIGNED_IN), h.auth.authorize(Permission.REPORT_DELAY))
    }

    @Test
    fun `valid sign in creates an expiring session and is audited`() = runTest {
        val result = h.auth.signIn(" d101 ", "2468")
        assertTrue(result is SignInResult.Success)
        val principal = h.auth.currentPrincipal() as Principal.Staff
        assertEquals("D101", principal.accountId)
        assertEquals(UserRole.DRIVER, principal.role)
        assertEquals(h.clock.now + LocalAuthRepository.SESSION_TTL_MILLIS, principal.expiresAtMillis)
        assertEquals("D101", h.sessions.session?.accountId)
        assertEquals(AuditAction.SIGN_IN, h.store.audit.value.last().action)
    }

    @Test
    fun `wrong pin and unknown ids are rejected, then locked out`() = runTest {
        repeat(LocalAuthRepository.MAX_FAILED_ATTEMPTS - 1) {
            assertTrue(h.auth.signIn("D101", "0000") is SignInResult.InvalidCredentials)
        }
        assertTrue(h.auth.signIn("D101", "0000") is SignInResult.LockedOut)
        // Even the right PIN is refused during the lockout.
        assertTrue(h.auth.signIn("D101", "2468") is SignInResult.LockedOut)
        h.clock.now += LocalAuthRepository.LOCKOUT_MILLIS + 1
        assertTrue(h.auth.signIn("D101", "2468") is SignInResult.Success)

        assertTrue(h.auth.signIn("ZZ999", "2468") is SignInResult.InvalidCredentials)
        assertTrue(h.store.audit.value.any { it.action == AuditAction.SIGN_IN_FAILED })
    }

    @Test
    fun `disabled accounts cannot sign in`() = runTest {
        assertEquals(SignInResult.AccountDisabled, h.auth.signIn("D199", "2468"))
        assertNull(h.sessions.session)
    }

    @Test
    fun `expired sessions are cleared and refused`() = runTest {
        h.auth.signIn("D101", "2468")
        h.clock.now += LocalAuthRepository.SESSION_TTL_MILLIS
        assertEquals(OpResult.Failed(OpError.SESSION_EXPIRED), h.auth.authorize(Permission.REPORT_DELAY))
        assertEquals(Principal.Passenger, h.auth.currentPrincipal())
        assertNull(h.sessions.session)
    }

    @Test
    fun `wrong role is forbidden even with a valid session`() = runTest {
        h.auth.signIn("CR01", "1357")
        assertEquals(OpResult.Failed(OpError.FORBIDDEN), h.auth.authorize(Permission.START_SERVICE_RUN))
        assertTrue(h.auth.authorize(Permission.PUBLISH_ALERT) is OpResult.Ok)
    }

    @Test
    fun `an account disabled after sign in loses access immediately`() = runTest {
        h.auth.signIn("D101", "2468")
        val creds = h.store.staffState.value.getValue("D101")
        h.store.staffState.value = h.store.staffState.value + ("D101" to creds.copy(account = creds.account.copy(active = false)))
        assertEquals(OpResult.Failed(OpError.ACCOUNT_DISABLED), h.auth.authorize(Permission.REPORT_DELAY))
    }

    @Test
    fun `sign out ends the session`() = runTest {
        h.auth.signIn("D101", "2468")
        h.auth.signOut()
        assertEquals(Principal.Passenger, h.auth.currentPrincipal())
        assertEquals(AuditAction.SIGN_OUT, h.store.audit.value.last().action)
    }
}
