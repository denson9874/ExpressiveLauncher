package com.android.systemui.shared.system

import android.app.Application
import android.os.DeadObjectException
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class ActivityManagerWrapperCurrentUserTest {

    @Test
    fun resolveCurrentUserId_returnsActiveUserInfoIdWhenPermitted() {
        val result = ActivityManagerWrapper.resolveCurrentUserId(
            { 10 },
            /* fallbackUserId = */ 0,
        )
        assertThat(result).isEqualTo(10)
    }

    @Test
    fun resolveCurrentUserId_returnsZeroWhenUserInfoIsNull() {
        val result = ActivityManagerWrapper.resolveCurrentUserId(
            { null },
            /* fallbackUserId = */ 12,
        )
        assertThat(result).isEqualTo(0)
    }

    @Test
    fun resolveCurrentUserId_fallsBackToProcessUserIdOnQueryUsersSecurityException() {
        val result = ActivityManagerWrapper.resolveCurrentUserId(
            {
                throw SecurityException(
                    "You either need MANAGE_USERS, CREATE_USERS, or QUERY_USERS permission to: query user",
                )
            },
            /* fallbackUserId = */ 0,
        )
        assertThat(result).isEqualTo(0)
    }

    @Test
    fun resolveCurrentUserId_rethrowsRemoteExceptionFromSystemServer() {
        assertThrows(RuntimeException::class.java) {
            ActivityManagerWrapper.resolveCurrentUserId(
                { throw DeadObjectException("system_server died") },
                /* fallbackUserId = */ 0,
            )
        }
    }
}
