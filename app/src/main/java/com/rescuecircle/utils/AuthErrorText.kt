package com.rescuecircle.utils

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.FirebaseTooManyRequestsException

/**
 * Plain-language text for a failed sign-in. Firebase answers a wrong password and an unregistered
 * email with the same error (so an attacker can't probe which emails exist), so the message names
 * both possibilities and says what to do about each instead of echoing Firebase's wording.
 */
object AuthErrorText {
    fun signIn(e: Throwable?): String = when (e) {
        is FirebaseAuthInvalidUserException ->
            "No account uses this email, or it has been disabled. Check the spelling or create an account."
        is FirebaseAuthInvalidCredentialsException ->
            "Wrong email or password. If the email isn't registered yet, create an account; " +
                "if you forgot your password, use Forgot password."
        is FirebaseTooManyRequestsException ->
            "Too many attempts. Wait a few minutes, or reset your password, then try again."
        is FirebaseNetworkException ->
            "No internet connection. Check your Wi-Fi or data and try again."
        else -> e?.message ?: "Sign in failed"
    }
}
