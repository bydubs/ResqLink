package com.rescuecircle.utils

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthErrorTextTest {
    @Test fun wrongPasswordOrUnregisteredEmailNamesBothAndTheNextStep() {
        val msg = AuthErrorText.signIn(FirebaseAuthInvalidCredentialsException("ERROR_INVALID_CREDENTIAL", "supplied auth credential is incorrect"))
        assertTrue(msg.contains("Wrong email or password"))
        assertTrue(msg.contains("create an account"))
        assertTrue(msg.contains("Forgot password"))
    }

    @Test fun unknownOrDisabledUser() {
        val msg = AuthErrorText.signIn(FirebaseAuthInvalidUserException("ERROR_USER_NOT_FOUND", "no user"))
        assertTrue(msg.startsWith("No account uses this email"))
    }

    @Test fun tooManyAttempts() {
        assertTrue(AuthErrorText.signIn(FirebaseTooManyRequestsException("blocked")).startsWith("Too many attempts"))
    }

    @Test fun offline() {
        assertTrue(AuthErrorText.signIn(FirebaseNetworkException("net")).startsWith("No internet"))
    }

    @Test fun otherErrorsKeepTheirOwnMessageOrAFallback() {
        assertEquals("boom", AuthErrorText.signIn(IllegalStateException("boom")))
        assertEquals("Sign in failed", AuthErrorText.signIn(null))
    }
}
