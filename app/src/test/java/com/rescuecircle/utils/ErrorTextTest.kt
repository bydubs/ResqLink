package com.rescuecircle.utils

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ErrorTextTest {
    @Test fun offlineAndWeakSignalGetOwnText() {
        assertEquals(ErrorText.WEAK_SIGNAL, ErrorText.of(java.net.SocketTimeoutException()))
        assertEquals(ErrorText.WEAK_SIGNAL, ErrorText.of(FirebaseFirestoreException("raw", Code.UNAVAILABLE)))
        assertEquals("No internet connection. Check your Wi-Fi or data and try again.", ErrorText.of(FirebaseNetworkException("raw")))
    }

    @Test fun neverEchoesTheExceptionWording() {
        val raw = "PERMISSION_DENIED: Missing or insufficient permissions."
        assertFalse(ErrorText.of(FirebaseFirestoreException(raw, Code.PERMISSION_DENIED)).contains("PERMISSION_DENIED"))
        assertEquals(ErrorText.GENERIC, ErrorText.of(IllegalStateException(raw)))
        assertEquals(ErrorText.GENERIC, ErrorText.of(null))
    }
}
