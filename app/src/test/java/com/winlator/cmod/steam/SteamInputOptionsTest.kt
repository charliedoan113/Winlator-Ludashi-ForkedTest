package com.winlator.cmod.steam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamInputOptionsTest {
    @Test fun updatesOnlyTheRequestedAppsSteamInputSetting() {
        val original = """
            "UserLocalConfigStore"
            {
                "apps"
                {
                    "123"
                    {
                        "UseSteamControllerConfig" "0"
                    }
                    "456"
                    {
                        "UseSteamControllerConfig" "1"
                    }
                }
            }
        """.trimIndent()

        val updated = SteamInputOptions.withAppSetting(original, 123, "UseSteamControllerConfig", "2")
        assertTrue(updated.contains("\"UseSteamControllerConfig\" \"2\""))
        assertTrue(updated.contains("\"456\""))
        assertTrue(updated.contains("\"UseSteamControllerConfig\" \"1\""))
    }

    @Test fun createsMissingAppSettingsAndCanRestoreSteamDefault() {
        val original = "\"UserLocalConfigStore\"\n{\n}\n"
        val enabled = SteamInputOptions.withAppSetting(original, 789, "UseSteamControllerConfig", "2")
        assertTrue(enabled.contains("\"789\""))
        assertTrue(enabled.contains("\"UseSteamControllerConfig\"\t\t\"2\""))

        val restored = SteamInputOptions.withoutAppSetting(enabled, 789, "UseSteamControllerConfig")
        assertFalse(restored.contains("UseSteamControllerConfig"))
        assertTrue(restored.contains("\"UserLocalConfigStore\""))
    }
}
