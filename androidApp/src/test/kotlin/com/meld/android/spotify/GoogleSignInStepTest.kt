package com.meld.android.spotify

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleSignInStepTest {
    @Test
    fun theHostsGooglesSignInPassesThroughStayInTheWindow() {
        // Where "Continue with Google" left for the browser: Google sets its session there after the password.
        assertTrue(isGoogleSignInStep("https://accounts.youtube.com/accounts/SetSID?ssdc=1&sidt=abc"))
        assertTrue(isGoogleSignInStep("https://accounts.google.com/v3/signin/identifier"))
        assertTrue(isGoogleSignInStep("https://gds.google.com/web/chip"))
        assertTrue(isGoogleSignInStep("https://accounts.google.it/accounts/SetSID"))
        assertTrue(isGoogleSignInStep("https://accounts.google.co.uk/accounts/SetSID"))
    }

    @Test
    fun whatOnlyLooksLikeGoogleDoesNot() {
        assertFalse(isGoogleSignInStep("http://accounts.google.com/"))
        assertFalse(isGoogleSignInStep("https://accounts.google.com.evil.example/"))
        assertFalse(isGoogleSignInStep("https://notgoogle.com/"))
        assertFalse(isGoogleSignInStep("https://user@accounts.google.com/"))
        assertFalse(isGoogleSignInStep("https://accounts.google.com:8443/"))
        assertFalse(isGoogleSignInStep("https://www.youtube.com/"))
        assertFalse(isGoogleSignInStep("https://example.com/?next=https://accounts.google.com/"))
        assertFalse(isGoogleSignInStep("intent://accounts.google.com/#Intent;end"))
        assertFalse(isGoogleSignInStep(""))
    }
}
