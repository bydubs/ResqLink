package com.rescuecircle.utils

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code

/** Plain-language text for a failed request, so a screen never shows an exception's own wording to a person. */
object ErrorText {
    const val GENERIC = "Something went wrong. Please try again."
    const val WEAK_SIGNAL = "The signal is too weak right now. Try again in a moment."

    fun of(e: Throwable?): String = when (e) {
        is FirebaseNetworkException, is java.net.UnknownHostException, is java.net.ConnectException ->
            "No internet connection. Check your Wi-Fi or data and try again."
        is java.net.SocketTimeoutException, is kotlinx.coroutines.TimeoutCancellationException -> WEAK_SIGNAL
        is FirebaseFirestoreException -> when (e.code) {
            Code.UNAVAILABLE, Code.DEADLINE_EXCEEDED -> WEAK_SIGNAL
            Code.PERMISSION_DENIED -> "Your account isn't allowed to do that."
            Code.UNAUTHENTICATED -> "Please sign in again."
            Code.NOT_FOUND -> "That item no longer exists."
            else -> GENERIC
        }
        is FirebaseAuthWeakPasswordException -> "That password is too weak. Use at least 6 characters."
        is FirebaseAuthUserCollisionException -> "An account with this email already exists. Sign in instead."
        is FirebaseAuthInvalidCredentialsException -> "Check the email address and try again."
        is FirebaseAuthInvalidUserException -> "No account uses this email."
        is FirebaseTooManyRequestsException -> "Too many attempts. Wait a few minutes and try again."
        else -> GENERIC
    }
}
