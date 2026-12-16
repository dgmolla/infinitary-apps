package com.getinfinitary.app

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.getinfinitary.kit.ApprovalKey
import com.getinfinitary.kit.ApprovalKeys
import com.getinfinitary.kit.JoinedMac
import com.getinfinitary.kit.PhoneContract
import com.getinfinitary.kit.PhoneJson
import com.getinfinitary.kit.PhoneKeptMacs
import com.getinfinitary.kit.PhoneMessages
import com.getinfinitary.kit.PhoneRequest
import com.getinfinitary.kit.PhoneSecrets
import com.getinfinitary.kit.SecretsHome
import com.getinfinitary.kit.StandInComputer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class PhoneSettingsScreensTest : PhoneScreenFixture() {
    /** INF-14041: the list opens on its First mate side with the computer; This phone holds Appearance and About's version. */
    @Test fun settingsOffersTheComputerAppearanceAndVersion() {
        inReach(StandInComputer(), appearance = PhoneAppearance(PreferencesSaved(context)))
        compose.onNodeWithTag("settings-button").performClick()
        compose.onNodeWithTag("settings-sheet").assertIsDisplayed()
        compose.onNodeWithTag("settings-computer").assertIsDisplayed()
        compose.onNodeWithTag("settings-appearance").assertDoesNotExist()
        picture("settings")
        compose.onNodeWithTag("settings-side-phone").performClick()
        compose.onNodeWithTag("settings-computer").assertDoesNotExist()
        picture("settings-this-phone")
        compose.onNodeWithTag("settings-about").performClick()
        compose.onNodeWithTag("settings-version").assertExists()
        compose.onNodeWithTag("settings-back").performClick()
        compose.onNodeWithTag("settings-appearance").performClick()
        compose.onNodeWithTag("phone-theme").assertExists()
        picture("settings-appearance")
    }

    /**
     * docs/android.md, "Google in Settings" and "Updating the computer": Settings names the computer's Google sign-in
     * under Integrations, the computer's page shows the computer's own update, and the line under the message box says
     * what the update waits on, with Update later.
     */
    @Test fun settingsShowsTheComputersGoogleSignInAndItsUpdate() {
        val computer = StandInComputer(mapOf(
            PhoneRequest.`integrations`.raw to PhoneJson.parse(
                """{"integrations":[{"id":"int-google","kind":"google","account":"ada@example.com","health":"ok","client":{"kept":true,"withoutDrive":true}}],"addable":[]}""",
            ),
            // The computer's answer, as src/shared/homeUpdate.ts shapes it, while it saves work before the restart.
            PhoneRequest.`homeUpdate`.raw to PhoneJson.parse(
                """{"version":"0.7.2-alpha.585","channel":"alpha","offered":"0.7.2-alpha.590","step":"saving","waitingFor":["Fix the footer"],"stops":{"tasks":["Fix the footer"],"jobs":0},"problem":null}""",
            ),
        ))
        inReach(computer, changes = listOf(PhoneContract.homeUpdate))
        until { computer.answer(); compose.onAllNodesWithTag("home-update-line").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("home-update-line").assertTextEquals("Saving work on Studio. Waiting for Fix the footer to finish what is running.")
        compose.onNodeWithTag("home-update-later").assertIsDisplayed()
        picture("home-update-line")

        compose.onNodeWithTag("settings-button").performClick()
        until { computer.answer(); compose.onAllNodesWithText("Google: ada@example.com").fetchSemanticsNodes().isNotEmpty() }
        picture("settings-integrations")
        compose.onNodeWithTag("settings-computer").performClick()
        compose.onNodeWithTag("settings-sheet").performScrollToNode(hasTestTag("home-update-status"))
        compose.onNodeWithTag("home-update-status").assertTextEquals("Saving work on Studio. Waiting for Fix the footer to finish what is running.")
        picture("settings-computer-update")
        compose.onNodeWithTag("settings-back").performClick()

        compose.onNodeWithTag("settings-sheet").performScrollToNode(hasTestTag("settings-integrations"))
        compose.onNodeWithTag("settings-integrations").performClick()
        until { computer.answer(); compose.onAllNodesWithTag("google-account").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("ada@example.com", substring = true) and hasTestTag("google-account")).assertIsDisplayed()
        compose.onNodeWithTag("google-client-state").assertTextEquals("Drive, Docs and Sheets not added")
        picture("settings-google")
    }

    /**
     * INF-13058: Google Play's Privacy policy declaration asks for a link to the policy within the app, and the iPhone's
     * About ends with one (docs/ios.md, "Settings"). Android's About, on This phone's side (INF-14041), ends with Privacy
     * policy too, under the version; Tab reaches it from the keyboard (docs/keyboard.md, "A new feature") and Enter opens
     * the published policy in the phone's browser.
     */
    @Test fun settingsAboutEndsWithThePrivacyPolicy() {
        inReach(StandInComputer())
        compose.onNodeWithTag("settings-button").performClick()
        compose.onNodeWithTag("settings-side-phone").performClick()
        compose.onNodeWithTag("settings-about").performClick()
        compose.onNodeWithTag("settings-sheet").performScrollToNode(hasTestTag("privacy-policy"))
        val link = compose.onNodeWithTag("privacy-policy").assertIsDisplayed().assertTextEquals("Privacy policy")
        assertTrue(
            "Privacy policy sits under the version",
            link.fetchSemanticsNode().boundsInRoot.top >= compose.onNodeWithTag("settings-version").fetchSemanticsNode().boundsInRoot.bottom,
        )
        picture("settings-privacy-policy")

        val window = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
        fun focused() = link.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true
        leaveTouchMode(window)
        repeat(20) { if (!focused()) press(window, android.view.KeyEvent.KEYCODE_TAB) }
        link.assertIsFocused()
        press(window, android.view.KeyEvent.KEYCODE_ENTER)
        val opened = org.robolectric.Shadows.shadowOf(context).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_VIEW, opened?.action)
        // src/shared/sitePages.ts, PRIVACY_POLICY_PAGE.
        assertEquals("https://getinfinitary.com/privacy/", opened?.dataString)
    }

    /**
     * INF-14041: Secrets approvals sits on This phone's side while the computer offers them, and its page goes back to the
     * list once the computer stops offering them, as Integrations and the computer's own pages do, never left blank.
     * The home stand-in answers as SecretsSettings.approvals does (src/core/secrets/settings.ts).
     */
    @Test fun secretsApprovalsLeavesForTheListOnceTheComputerStopsOfferingThem() {
        var available = true
        val home = SecretsHome { channel, _ ->
            require(channel == PhoneRequest.`secretApprovals`) { "No answer for $channel" }
            PhoneJson.parse(
                if (available) """{"availability":"available","home":"c41a5779-70bc-400b-929d-19f4c4ed06ea","offered":false,"waiting":[]}"""
                else """{"availability":"locked","home":"c41a5779-70bc-400b-929d-19f4c4ed06ea","offered":false,"waiting":[]}""",
            )
        }
        // No key kept yet: the phone has not offered one, so nothing here makes or signs with a key.
        val keys = object : ApprovalKeys {
            override suspend fun load(): ApprovalKey? = null
            override suspend fun create(): ApprovalKey = error("The test offers no key")
            override suspend fun replace(damage: ApprovalKey.Damage): ApprovalKey = error("The test offers no key")
            override val confirmation: String get() = "your fingerprint, face or screen lock"
        }
        val secrets = PhoneSecrets(home, "Pixel", keys, scope)
        runBlocking { secrets.read() }
        inReach(StandInComputer(), secrets = secrets)
        compose.onNodeWithTag("settings-button").performClick()
        compose.onNodeWithTag("settings-side-phone").performClick()
        compose.onNodeWithTag("settings-approvals").assertTextContains(PhoneMessages.`phoneSettingsStateOff`()).performClick()
        compose.onNodeWithTag("approval-switch").assertExists()
        available = false
        runBlocking { secrets.read() }
        until { compose.onAllNodesWithTag("settings-about").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("settings-approvals").assertDoesNotExist()
        compose.onNodeWithTag("approval-switch").assertDoesNotExist()
    }

    /** Settings, then its Appearance page. */
    private fun pictureSettings(look: String, dark: Boolean = false) {
        inReach(StandInComputer(), dark = dark, appearance = PhoneAppearance(PreferencesSaved(context)))
        compose.onNodeWithTag("settings-button").performClick()
        compose.onNodeWithTag("settings-computer").assertIsDisplayed()
        picture("settings-$look")
        compose.onNodeWithTag("settings-side-phone").performClick()
        compose.onNodeWithTag("settings-about").assertIsDisplayed()
        picture("settings-this-phone-$look")
        compose.onNodeWithTag("settings-appearance").performClick()
        compose.onNodeWithTag("phone-theme").assertExists()
        picture("settings-appearance-$look")
    }

    /** A second computer kept beside the shown one, as a phone that joined two keeps them. */
    private val laptop = JoinedMac(listOf("10.0.0.4:47623"), "b".repeat(43), "phone-2", "Laptop")

    private fun keepTwo() = JoinedStore(context.noBackupFilesDir).write(PhoneKeptMacs(mac, listOf(laptop)))

    /** Your computer with two computers kept: the shown one with Leave, the other with its look under way, and Add another. */
    private fun pictureYourComputer(look: String, dark: Boolean = false) {
        keepTwo()
        inReach(StandInComputer(), dark = dark, appearance = PhoneAppearance(PreferencesSaved(context)))
        compose.onNodeWithTag("settings-button").performClick()
        compose.onNodeWithTag("settings-computer").performClick()
        compose.onNodeWithTag("kept-computer").assertIsDisplayed()
        compose.onNodeWithTag("add-computer").assertIsDisplayed()
        picture("your-computer-$look")
    }

    @Test fun yourComputerLight() = pictureYourComputer("light")
    @Test @Config(qualifiers = "+night") fun yourComputerDark() = pictureYourComputer("dark", dark = true)
    @Test @Config(fontScale = 2.0f) fun yourComputerAtTwiceTheTextSize() = pictureYourComputer("text-200")

    /** Add another computer: the first screen's ways in under its own title, with Cancel and no sample. */
    @Test fun addAnotherComputer() {
        keepTwo()
        val home = PhoneHome(context, scope, "1.0.0")
        home.addAnother()
        compose.setContent { PhoneLook(dark = false) { JoinScreen(home) } }
        compose.onNodeWithTag("join-cancel").assertIsDisplayed()
        compose.onNodeWithTag("open-sample").assertDoesNotExist()
        picture("add-another")
    }

    @Test @Config(qualifiers = "+night") fun settingsInDark() = pictureSettings("dark", dark = true)
    @Test @Config(qualifiers = "+ar") fun settingsInArabic() = pictureSettings("arabic")
    @Test @Config(fontScale = 2.0f) fun settingsAtTwiceTheTextSize() = pictureSettings("text-200")
    @Test @Config(qualifiers = WIDE) fun settingsOnAWideTablet() = pictureSettings("wide")

    /**
     * INF-11905: Appearance's Language row names the language the app speaks in that language's own name, as the
     * iPhone's Language row does, beside its way to Android's language page.
     */
    private fun languageRowNames(name: String, look: String) {
        inReach(StandInComputer(), appearance = PhoneAppearance(PreferencesSaved(context)))
        compose.onNodeWithTag("settings-button").performClick()
        compose.onNodeWithTag("settings-side-phone").performClick()
        compose.onNodeWithTag("settings-appearance").performClick()
        compose.onNodeWithTag("settings-sheet").performScrollToNode(hasTestTag("settings-language"))
        picture("settings-language-$look")
        compose.onNodeWithTag("settings-language").assertTextContains(name)
        compose.onNodeWithTag("settings-language").assertTextContains(PhoneMessages.`phoneSettingsLanguageOpen`())
    }

    @Test fun languageRowInEnglish() = languageRowNames("English", "english")
    @Test @Config(qualifiers = "+ar") fun languageRowInArabic() = languageRowNames("العربية", "arabic")
    @Test @Config(qualifiers = "+ja") fun languageRowInJapanese() = languageRowNames("日本語", "japanese")

    /** A phone language the catalog lacks, such as Swahili, leaves the app speaking English, and the row says so. */
    @Test @Config(qualifiers = "+sw") fun languageRowForALanguageTheCatalogLacks() = languageRowNames("English", "swahili")
}
