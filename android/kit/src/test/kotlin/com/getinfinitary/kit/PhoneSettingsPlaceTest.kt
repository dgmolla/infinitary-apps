package com.getinfinitary.kit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A panel's `openSettings` on the phone, as the iPhone kit's PhoneSettingsPlaceTests hold it (docs/ios.md, "Panels"). */
class PhoneSettingsPlaceTest {
    @Test fun aRuleOpensItsOwnPageInAutomation() {
        assertEquals(PhoneSettingsPlace.Detail.Rule("rule-7"), PhoneSettingsPlace.of("automation", "rule-7")?.detail)
        assertNull(PhoneSettingsPlace.of("automation", null)?.detail)
    }

    @Test fun aProjectOpensItsOwnPageInProjects() {
        assertEquals(PhoneSettingsPlace.Detail.Project("phone-website"), PhoneSettingsPlace.of("projects", "phone-website")?.detail)
    }

    @Test fun aKeptJobOpensAutomationSinceThePhoneListsNoKeptJobs() {
        val place = PhoneSettingsPlace.of("automation", "kept:INF-12-backup")
        assertEquals(PhoneSettingsPlace.Section.Automation, place?.section)
        assertNull(place?.detail)
    }

    @Test fun theDesktopsIntelligenceIdOpensIntelligence() {
        assertEquals(PhoneSettingsPlace.Section.Intelligence, PhoneSettingsPlace.of("subscriptions", null)?.section)
    }

    /** INF-14041's approved plan: the desktop's General opens About and its Devices the computer's own page. */
    @Test fun theDesktopsGeneralOpensAboutAndDevicesTheComputersPage() {
        assertEquals(PhoneSettingsPlace.Section.About, PhoneSettingsPlace.of("general", null)?.section)
        assertEquals(PhoneSettingsPlace.Section.Computer, PhoneSettingsPlace.of("devices", null)?.section)
    }

    @Test fun aSectionThePhoneDoesNotHaveOpensNothing() {
        for (section in listOf("panels", "keyboard", "secrets", "observe", "intelligence", "my-plugin")) {
            assertNull(section, PhoneSettingsPlace.of(section, null))
        }
    }
}
