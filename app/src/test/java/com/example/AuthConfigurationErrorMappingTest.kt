package com.example

import android.app.Activity
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.firebase.AuthState
import com.example.data.firebase.FirebaseAuthService
import com.example.ui.screens.auth.LoginScreen
import com.example.ui.theme.MyApplicationTheme
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class AuthConfigurationErrorMappingTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        clearFirebaseApps()
    }

    @After
    fun tearDown() {
        clearFirebaseApps()
    }

    private fun clearFirebaseApps() {
        FirebaseApp.getApps(context).toList().forEach { app ->
            runCatching { app.delete() }
        }
    }

    private fun initializeDemoFirebaseApp() {
        val options = com.google.firebase.FirebaseOptions.Builder()
            .setProjectId(com.example.data.firebase.FirebaseEnvironment.DEMO_PROJECT)
            .setApplicationId("1:123456789000:android:demo1234567890abcd")
            .setApiKey("AIzaSyTestOnlyDemoPlaceholderKey")
            .build()
        FirebaseApp.initializeApp(context, options)
    }

    @Test
    fun unavailableConfigAuth_failsClosedAcrossAllAuthMethods() = runBlocking {
        assertTrue("Precondition: FirebaseApp must be cleared", FirebaseApp.getApps(context).isEmpty())

        val authService = FirebaseAuthService(context)
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val expectedMsg = FirebaseAuthService.FIREBASE_CONFIG_UNAVAILABLE_MSG

        var sent = false
        var autoVerified = false
        var otpError: String? = null

        authService.sendPhoneOtp(
            activity = activity,
            phoneNumber = "+919876543210",
            onCodeSent = { sent = true },
            onError = { otpError = it },
            onAutoVerified = { autoVerified = true }
        )

        assertFalse("OTP must not be treated as sent without a configured auth backend", sent)
        assertFalse("Auto verification must never occur without a configured auth backend", autoVerified)
        assertEquals(expectedMsg, otpError)
        assertEquals(AuthState.Error(expectedMsg), authService.authState.value)
        assertNull(authService.currentUid)

        val verifyResult = authService.verifyPhoneOtp("missing-verification-id", "123456")
        assertTrue(verifyResult.isFailure)
        assertEquals(expectedMsg, verifyResult.exceptionOrNull()?.message)
        assertNull(authService.currentUid)

        val googleResult = authService.signInWithGoogle(context, webClientId = null)
        assertTrue(googleResult.isFailure)
        assertEquals(expectedMsg, googleResult.exceptionOrNull()?.message)
        assertNull(authService.currentUid)

        val emailResult = authService.signInWithEmail("owner@example.com", "Secret123!")
        assertTrue(emailResult.isFailure)
        assertEquals(expectedMsg, emailResult.exceptionOrNull()?.message)
        assertNull(authService.currentUid)
    }

    @Test
    fun demoWithoutEmulatorAuth_failsClosedAcrossAllAuthMethods() = runBlocking {
        initializeDemoFirebaseApp()
        val authService = FirebaseAuthService(context)
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val expectedMsg = FirebaseAuthService.DEMO_EMULATOR_REQUIRED_MSG

        var otpError: String? = null
        authService.sendPhoneOtp(
            activity = activity,
            phoneNumber = "+919876543210",
            onCodeSent = {},
            onError = { otpError = it },
            onAutoVerified = {}
        )
        assertEquals(expectedMsg, otpError)
        assertEquals(AuthState.Error(expectedMsg), authService.authState.value)
        assertNull(authService.currentUid)

        val emailResult = authService.signInWithEmail("owner@example.com", "Secret123!")
        assertTrue(emailResult.isFailure)
        assertEquals(expectedMsg, emailResult.exceptionOrNull()?.message)
        assertNull(authService.currentUid)
    }

    @Test
    fun phoneOtpAttemptInUnconfiguredPreview_displaysClearMessageInsteadOfGenericError() {
        val authService = FirebaseAuthService(context)
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()

        compose.setContent {
            MyApplicationTheme {
                LoginScreen(
                    isTamil = false,
                    isOnline = true,
                    onLoginSuccess = { _, _ -> },
                    onSendOtpRequested = { phone, onSent, onError ->
                        authService.sendPhoneOtp(
                            activity = activity,
                            phoneNumber = phone,
                            onCodeSent = { onSent() },
                            onError = onError,
                            onAutoVerified = {}
                        )
                    }
                )
            }
        }

        compose.onNodeWithTag("login_phone_input").performTextInput("9876543210")
        compose.onNodeWithTag("send_otp_button").performClick()

        compose.onNodeWithText("Firebase configuration unavailable").assertIsDisplayed()
        compose.onNodeWithText("google-services.json", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Something went wrong").assertDoesNotExist()
        compose.onNodeWithText("We couldn't complete your request. Please try again.").assertDoesNotExist()
    }

    @Test
    fun phoneOtpAttemptInDemoWithoutEmulator_displaysDemoEmulatorRequiredBanner() {
        initializeDemoFirebaseApp()
        val authService = FirebaseAuthService(context)
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()

        compose.setContent {
            MyApplicationTheme {
                LoginScreen(
                    isTamil = false,
                    isOnline = true,
                    onLoginSuccess = { _, _ -> },
                    onSendOtpRequested = { phone, onSent, onError ->
                        authService.sendPhoneOtp(
                            activity = activity,
                            phoneNumber = phone,
                            onCodeSent = { onSent() },
                            onError = onError,
                            onAutoVerified = {}
                        )
                    }
                )
            }
        }

        compose.onNodeWithTag("login_phone_input").performTextInput("9876543210")
        compose.onNodeWithTag("send_otp_button").performClick()

        compose.onNodeWithText("Demo emulator required").assertIsDisplayed()
        compose.onNodeWithText("demo-aidhunt-v16", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Something went wrong").assertDoesNotExist()
    }

    @Test
    fun tamilMissingConfigError_displaysClearTamilConfigurationMessage() {
        compose.setContent {
            MyApplicationTheme {
                LoginScreen(
                    isTamil = true,
                    isOnline = true,
                    onLoginSuccess = { _, _ -> },
                    errorMessage = FirebaseAuthService.FIREBASE_CONFIG_UNAVAILABLE_MSG
                )
            }
        }

        compose.onNodeWithText("Firebase கட்டமைப்பு இல்லை").assertIsDisplayed()
        compose.onNodeWithText("google-services.json", substring = true).assertIsDisplayed()
        compose.onNodeWithText("ஏதோ தவறு நடந்துவிட்டது").assertDoesNotExist()
    }

    @Test
    fun tamilDemoEmulatorError_displaysClearTamilDemoEmulatorMessage() {
        compose.setContent {
            MyApplicationTheme {
                LoginScreen(
                    isTamil = true,
                    isOnline = true,
                    onLoginSuccess = { _, _ -> },
                    errorMessage = FirebaseAuthService.DEMO_EMULATOR_REQUIRED_MSG
                )
            }
        }

        compose.onNodeWithText("டெமோ எமுலேட்டர் தேவை").assertIsDisplayed()
        compose.onNodeWithText("demo-aidhunt-v16", substring = true).assertIsDisplayed()
        compose.onNodeWithText("ஏதோ தவறு நடந்துவிட்டது").assertDoesNotExist()
    }

    @Test
    fun recaptchaAndPlayIntegrityErrorCodes_matchCleanlyAcrossVariants() {
        assertTrue(FirebaseAuthService.isWebVerificationCanceled("ERROR_WEB_CONTEXT_CANCELED", null))
        assertTrue(FirebaseAuthService.isWebVerificationCanceled(null, "The web operation was canceled by the user."))
        assertTrue(FirebaseAuthService.isAppVerificationError("ERROR_MISSING_CLIENT_IDENTIFIER", null))
        assertTrue(FirebaseAuthService.isAppVerificationError(null, "MISSING_CLIENT_IDENTIFIER"))
        assertTrue(FirebaseAuthService.isAppVerificationError(null, "CAPTCHA_CHECK_FAILED"))
        assertTrue(FirebaseAuthService.isAppVerificationError(null, "Play Integrity token fetch failed"))
        assertTrue(FirebaseAuthService.isAppVerificationError(null, "No Recaptcha Enterprise siteKey configured"))
        assertFalse(FirebaseAuthService.isAppVerificationError(null, "Network timeout"))
    }

    @Test
    fun webVerificationCanceledAndAppVerificationErrors_renderFriendlyEnglishAndTamilDialogs() {
        var attempts = 0
        compose.setContent {
            MyApplicationTheme {
                LoginScreen(
                    isTamil = false,
                    isOnline = true,
                    onLoginSuccess = { _, _ -> },
                    onSendOtpRequested = { _, onSent, onError ->
                        attempts++
                        if (attempts == 1) {
                            onError("The web operation was canceled by the user.")
                        } else {
                            onSent()
                        }
                    }
                )
            }
        }

        compose.onNodeWithTag("login_phone_input").performTextInput("9876543210")
        compose.onNodeWithTag("send_otp_button").performClick()

        compose.onNodeWithText("Verification canceled").assertIsDisplayed()
        compose.onNodeWithText("Something went wrong").assertDoesNotExist()

        compose.onNodeWithTag("error_primary_action").performClick()
        assertEquals(2, attempts)
        compose.onNodeWithTag("custom_error_dialog").assertDoesNotExist()
    }

    @Test
    fun underscoreVerificationCodes_renderAppVerificationDialogInTamil() {
        compose.setContent {
            MyApplicationTheme {
                LoginScreen(
                    isTamil = true,
                    isOnline = true,
                    onLoginSuccess = { _, _ -> },
                    errorMessage = "ERROR_MISSING_CLIENT_IDENTIFIER: MISSING_CLIENT_IDENTIFIER"
                )
            }
        }

        compose.onNodeWithText("செயலி சரிபார்ப்பு தேவை").assertIsDisplayed()
        compose.onNodeWithText("ஏதோ தவறு நடந்துவிட்டது").assertDoesNotExist()
    }

    @Test
    fun androidManifest_declaresCustomTabsAndHttpsQueriesForRecaptchaFallback() {
        val manifestFile = listOf(
            java.io.File("src/main/AndroidManifest.xml"),
            java.io.File("app/src/main/AndroidManifest.xml")
        ).firstOrNull { it.isFile }
        assertTrue("Expected AndroidManifest.xml to be present", manifestFile != null)
        val xml = manifestFile!!.readText()
        assertTrue(
            "Manifest <queries> must declare CustomTabsService for Firebase RecaptchaActivity",
            xml.contains("android.support.customtabs.action.CustomTabsService")
        )
        assertTrue(
            "Manifest <queries> must declare BROWSABLE https VIEW intent for browser reCAPTCHA fallback",
            xml.contains("android.intent.category.BROWSABLE") && xml.contains("android:scheme=\"https\"")
        )
    }
}
