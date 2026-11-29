package ai.sol.next

import ai.sol.next.battery.SolBatteryHealthEngine
import ai.sol.next.bluetooth.BtEqPreset
import ai.sol.next.office.OfficeDocKind
import ai.sol.next.ui.theme.SolContrastCalibrator
import ai.sol.next.ui.theme.SolOklchColor
import ai.sol.next.ui.theme.SolOpenSourceThemeEngine
import ai.sol.next.ui.theme.SolOpticsThemeEngine
import ai.sol.next.ui.theme.SolThemePreset
import ai.sol.next.ui.theme.SolUiStyle
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SolV950ModulesTest {

    @Test
    fun allTwelveOriginalThemesAcrossFourStylesAchieveWcagAaa() {
        assertEquals(12, SolThemePreset.entries.size)
        assertEquals(4, SolUiStyle.entries.size)

        // Exact WCAG 2.1 boundary sanity check (black on white = 21.0:1) & OKLCH calibrator upgrade check
        assertTrue(SolContrastCalibrator.contrastRatio(Color.Black, Color.White) > 20.99)
        assertEquals(1.0, SolContrastCalibrator.contrastRatio(Color.White, Color.White), 0.001)
        val upgradedLightInk = SolContrastCalibrator.ensureContrast(Color(0xFF777777), Color.White, SolContrastCalibrator.WCAG_AAA_NORMAL)
        assertTrue(SolContrastCalibrator.contrastRatio(upgradedLightInk, Color.White) >= SolContrastCalibrator.WCAG_AAA_NORMAL)
        val upgradedDarkInk = SolContrastCalibrator.ensureContrast(Color(0xFF777777), Color(0xFF101010), SolContrastCalibrator.WCAG_AAA_NORMAL)
        assertTrue(SolContrastCalibrator.contrastRatio(upgradedDarkInk, Color(0xFF101010)) >= SolContrastCalibrator.WCAG_AAA_NORMAL)

        // Exact APCA-W3 (0.0.98G-4g) polarity & boundary checks (+106.04 BoW, -107.88 WoB)
        val apcaBowMax = SolContrastCalibrator.apcaContrastLc(Color.Black, Color.White)
        val apcaWobMax = SolContrastCalibrator.apcaContrastLc(Color.White, Color.Black)
        assertTrue("Expected BoW max Lc near +106, got $apcaBowMax", apcaBowMax in 105.0..107.0)
        assertTrue("Expected WoB max Lc near -108, got $apcaWobMax", apcaWobMax in -109.0..-107.0)
        assertEquals(0.0, SolContrastCalibrator.apcaContrastLc(Color.White, Color.White), 0.001)

        // Legacy third-party IDs migrate gracefully without crashing
        for (legacyId in listOf("catppuccin", "nord", "rose_pine", "tokyo_night", "gruvbox", "dracula", "solarized", "everforest", "swiss_ink")) {
            val migrated = SolThemePreset.fromId(legacyId)
            assertTrue(migrated in SolThemePreset.entries)
        }
        assertEquals(SolThemePreset.ORBIT_CLASSIC, SolThemePreset.fromId("unknown_theme_id"))

        var checkedPalettes = 0
        try {
            SolOpenSourceThemeEngine.setEyeCareWarmth(0f)
            for (preset in SolThemePreset.entries) {
                assertEquals(preset, SolThemePreset.fromId(preset.id))
                assertTrue(preset.displayNameZh.isNotBlank())
                assertTrue(preset.poeticDescriptorZh.isNotBlank())
                assertTrue(preset.licenseTag == "Sol 原创" || preset.licenseTag == "WCAG AAA")
                for (style in SolUiStyle.entries) {
                    assertEquals(style, SolUiStyle.fromId(style.id))
                    val light = SolOpenSourceThemeEngine.resolvePalette(preset, isDark = false, style = style, eyeCareWarmth = 0f)
                    val dark = SolOpenSourceThemeEngine.resolvePalette(preset, isDark = true, style = style, eyeCareWarmth = 0f)
                    assertEquals(light, SolOpticsThemeEngine.resolvePalette(preset, isDark = false, style = style, eyeCareWarmth = 0f))
                    assertTrue(!light.isDark && dark.isDark)
                    assertTrue(light.bg != light.ink)
                    assertTrue(dark.bg != dark.ink)

                    for (spec in listOf(light, dark)) {
                        val effectiveSurface = SolContrastCalibrator.compositeOver(spec.surface, spec.bg)
                        val inkRatio = SolContrastCalibrator.contrastRatio(spec.ink, spec.bg)
                        val ink2Ratio = SolContrastCalibrator.contrastRatio(spec.ink2, spec.bg)
                        val accentRatio = SolContrastCalibrator.contrastRatio(spec.onAccent, spec.accent)
                        val inkApcaBg = SolContrastCalibrator.absApcaLc(spec.ink, spec.bg)
                        val inkApcaSurface = SolContrastCalibrator.absApcaLc(spec.ink, effectiveSurface)
                        val ink2ApcaBg = SolContrastCalibrator.absApcaLc(spec.ink2, spec.bg)

                        assertTrue(
                            "Expected WCAG AAA (>=7.0) for ${preset.id}/${style.id}/dark=${spec.isDark}, got $inkRatio",
                            inkRatio >= SolContrastCalibrator.WCAG_AAA_NORMAL,
                        )
                        assertTrue(
                            "Expected WCAG AA (>=4.5) for ink2 on ${preset.id}/${style.id}/dark=${spec.isDark}, got $ink2Ratio",
                            ink2Ratio >= SolContrastCalibrator.WCAG_AA_NORMAL,
                        )
                        assertTrue(
                            "Expected WCAG AA (>=4.5) for onAccent on ${preset.id}/${style.id}/dark=${spec.isDark}, got $accentRatio",
                            accentRatio >= SolContrastCalibrator.WCAG_AA_NORMAL,
                        )
                        assertTrue(
                            "Expected APCA |Lc| >= 75.0 on bg for ${preset.id}/${style.id}/dark=${spec.isDark}, got $inkApcaBg",
                            inkApcaBg >= SolContrastCalibrator.APCA_BODY_MIN_LC,
                        )
                        assertTrue(
                            "Expected APCA |Lc| >= 75.0 on surface for ${preset.id}/${style.id}/dark=${spec.isDark}, got $inkApcaSurface",
                            inkApcaSurface >= SolContrastCalibrator.APCA_BODY_MIN_LC,
                        )
                        assertTrue(
                            "Expected APCA |Lc| >= 60.0 for ink2 on ${preset.id}/${style.id}/dark=${spec.isDark}, got $ink2ApcaBg",
                            ink2ApcaBg >= SolContrastCalibrator.APCA_SECONDARY_MIN_LC,
                        )
                        assertTrue(SolContrastCalibrator.wcagBadge(spec).startsWith("WCAG AAA"))
                        checkedPalettes++
                    }
                }
            }
        } finally {
            SolOpenSourceThemeEngine.setEyeCareWarmth(0f)
        }
        assertEquals(96, checkedPalettes)
    }

    @Test
    fun oklchColorSpaceRoundTripAndPerceptualTransformsAreAccurate() {
        val sampleColors = buildList {
            add(Color.Black)
            add(Color.White)
            add(Color.Red)
            add(Color.Green)
            add(Color.Blue)
            add(Color(0xFF1565D8))
            add(Color(0xFF1F6E6C))
            add(Color(0xFFA85408))
            add(Color(0xFF6C42C2))
            add(Color(0x80B83B4E))
            for (preset in SolThemePreset.entries) {
                addAll(preset.lightSwatches)
                addAll(preset.darkSwatches)
            }
        }

        for (color in sampleColors) {
            val oklch = SolOklchColor.srgbToOklch(color)
            val reconstructed = SolOklchColor.oklchToSrgb(oklch.l, oklch.c, oklch.h, oklch.alpha)
            assertTrue("OKLCH L out of bounds: ${oklch.l}", oklch.l in 0.0..1.0)
            assertTrue("OKLCH C negative: ${oklch.c}", oklch.c >= 0.0)
            assertTrue("OKLCH H out of bounds: ${oklch.h}", oklch.h in 0.0..360.0)
            assertTrue(
                "OKLCH red round-trip drift >= 0.01 for $color -> $reconstructed",
                abs(color.red - reconstructed.red) < 0.01f,
            )
            assertTrue(
                "OKLCH green round-trip drift >= 0.01 for $color -> $reconstructed",
                abs(color.green - reconstructed.green) < 0.01f,
            )
            assertTrue(
                "OKLCH blue round-trip drift >= 0.01 for $color -> $reconstructed",
                abs(color.blue - reconstructed.blue) < 0.01f,
            )
            assertEquals(color.alpha, reconstructed.alpha, 0.001f)
        }

        val accent = Color(0xFF1F6E6C)
        val lighter = SolOklchColor.shiftLightnessOklch(accent, 0.78)
        val darker = SolOklchColor.shiftLightnessOklch(accent, 0.32)
        assertTrue(SolOklchColor.srgbToOklch(lighter).l > SolOklchColor.srgbToOklch(accent).l)
        assertTrue(SolOklchColor.srgbToOklch(darker).l < SolOklchColor.srgbToOklch(accent).l)

        val fullRotation = SolOklchColor.harmonizeAccentOklch(accent, 360.0)
        assertTrue(abs(accent.red - fullRotation.red) < 0.01f)
        assertTrue(abs(accent.green - fullRotation.green) < 0.01f)
        assertTrue(abs(accent.blue - fullRotation.blue) < 0.01f)

        val harmonized = SolOklchColor.harmonizeAccentOklch(accent, 45.0)
        val baseHue = SolOklchColor.srgbToOklch(accent).h
        val rotHue = SolOklchColor.srgbToOklch(harmonized).h
        val hueDiff = ((rotHue - baseHue) % 360.0 + 360.0) % 360.0
        assertEquals(45.0, hueDiff, 2.0)
    }

    @Test
    fun opticalEyeCareWarmthReducesBlueLuminanceWhilePreservingWcagAaa() {
        try {
            // Exact 6500K <-> 2700K Planckian blackbody color-temperature mapping
            assertEquals(6500, SolOpenSourceThemeEngine.colorTemperatureKelvin(0f))
            assertEquals(2700, SolOpenSourceThemeEngine.colorTemperatureKelvin(1f))
            assertTrue(SolOpenSourceThemeEngine.colorTemperatureKelvin(0.5f) in 4550..4650)

            SolOpenSourceThemeEngine.setEyeCareWarmth(0.8f)
            assertEquals(0.8f, SolOpenSourceThemeEngine.eyeCareWarmthFlow.value, 0.001f)
            assertTrue(SolOpenSourceThemeEngine.colorTemperatureKelvin(0.8f) < 5000)

            // Monotonic linear-light Planckian short-wavelength blue attenuation from 6500K -> 4600K -> 2700K
            val white6500 = SolOpenSourceThemeEngine.applyEyeCareWarmth(Color.White, 0f)
            val white4600 = SolOpenSourceThemeEngine.applyEyeCareWarmth(Color.White, 0.5f)
            val white2700 = SolOpenSourceThemeEngine.applyEyeCareWarmth(Color.White, 1.0f)
            assertTrue(SolContrastCalibrator.blueLuminance(white4600) < SolContrastCalibrator.blueLuminance(white6500))
            assertTrue(SolContrastCalibrator.blueLuminance(white2700) < SolContrastCalibrator.blueLuminance(white4600))
            assertTrue(SolContrastCalibrator.blueLuminance(white2700) < SolContrastCalibrator.blueLuminance(white6500) * 0.45)

            for (warmth in listOf(0.8f, 1.0f)) {
                for (preset in SolThemePreset.entries) {
                    for (style in SolUiStyle.entries) {
                        for (isDark in listOf(false, true)) {
                            val neutral = SolOpenSourceThemeEngine.resolvePalette(
                                preset = preset,
                                isDark = isDark,
                                style = style,
                                eyeCareWarmth = 0f,
                            )
                            val warm = SolOpenSourceThemeEngine.resolvePalette(
                                preset = preset,
                                isDark = isDark,
                                style = style,
                                eyeCareWarmth = warmth,
                            )

                            // Blue luminance measurably reduced on surfaces & text
                            val neutralBgBlueLum = SolContrastCalibrator.blueLuminance(neutral.bg)
                            val warmBgBlueLum = SolContrastCalibrator.blueLuminance(warm.bg)
                            val neutralInkBlueLum = SolContrastCalibrator.blueLuminance(neutral.ink)
                            val warmInkBlueLum = SolContrastCalibrator.blueLuminance(warm.ink)
                            assertTrue(
                                "Expected warm bg blue luminance ($warmBgBlueLum) < neutral ($neutralBgBlueLum) for ${preset.id}/dark=$isDark/w=$warmth",
                                warmBgBlueLum < neutralBgBlueLum,
                            )
                            assertTrue(
                                "Expected warm ink blue luminance ($warmInkBlueLum) < neutral ($neutralInkBlueLum) for ${preset.id}/dark=$isDark/w=$warmth",
                                warmInkBlueLum < neutralInkBlueLum,
                            )

                            // Both WCAG AAA (>=7.0) and APCA (|Lc| >= 75.0) strictly preserved under Planckian adaptation
                            val warmContrast = SolContrastCalibrator.contrastRatio(warm.ink, warm.bg)
                            val warmApca = SolContrastCalibrator.absApcaLc(warm.ink, warm.bg)
                            assertTrue(
                                "Expected warm WCAG AAA (>=7.0) for ${preset.id}/${style.id}/dark=$isDark/w=$warmth, got $warmContrast",
                                warmContrast >= SolContrastCalibrator.WCAG_AAA_NORMAL,
                            )
                            assertTrue(
                                "Expected warm APCA |Lc| >= 75.0 for ${preset.id}/${style.id}/dark=$isDark/w=$warmth, got $warmApca",
                                warmApca >= SolContrastCalibrator.APCA_BODY_MIN_LC,
                            )
                        }
                    }
                }
            }
        } finally {
            SolOpenSourceThemeEngine.setEyeCareWarmth(0f)
        }
    }

    @Test
    fun batteryHealthHardwareNormalizersAndGradingAreAccurate() {
        // OEM microamps vs milliamps & sign normalization
        assertEquals(4500, SolBatteryHealthEngine.normalizeCurrentMa(-4_500_000, isCharging = true))
        assertEquals(1800, SolBatteryHealthEngine.normalizeCurrentMa(1800, isCharging = true))
        assertEquals(-420, SolBatteryHealthEngine.normalizeCurrentMa(420_000, isCharging = false))
        assertEquals(-380, SolBatteryHealthEngine.normalizeCurrentMa(-380, isCharging = false))

        // Health grading
        val (sScore, sGrade) = SolBatteryHealthEngine.computeHealthScore(
            healthPercent = 96,
            hardwareHealthOk = true,
            tempC = 30.0f,
            cycleCount = 80,
        )
        assertTrue(sScore >= 92)
        assertTrue(sGrade.contains("S"))

        val (lowScore, lowGrade) = SolBatteryHealthEngine.computeHealthScore(
            healthPercent = 66,
            hardwareHealthOk = false,
            tempC = 46.5f,
            cycleCount = 920,
        )
        assertTrue(lowScore < 70)
        assertTrue(lowGrade.contains("C") || lowGrade.contains("D"))

        // Power tier labels
        assertTrue(SolBatteryHealthEngine.formatChargeSpeedTier(33.0f, isCharging = true).contains("快充"))
        assertTrue(SolBatteryHealthEngine.formatChargeSpeedTier(1.5f, isCharging = false).contains("放电") || SolBatteryHealthEngine.formatChargeSpeedTier(1.5f, isCharging = false).contains("待机"))
    }

    @Test
    fun bluetoothEqPresetsAndOfficeKindsAreComplete() {
        assertEquals(6, BtEqPreset.entries.size)
        for (preset in BtEqPreset.entries) {
            assertEquals(preset, BtEqPreset.fromId(preset.id))
            assertEquals(5, preset.bandGainsDb.size)
            assertTrue(preset.bassBoostStrength in 0..1000)
        }
        assertEquals(OfficeDocKind.DOCX, OfficeDocKind.fromFileName("周报.docx"))
        assertEquals(OfficeDocKind.XLSX, OfficeDocKind.fromFileName("预算.xlsx"))
        assertEquals(OfficeDocKind.PPTX, OfficeDocKind.fromFileName("汇报.pptx"))
        assertEquals(OfficeDocKind.PDF, OfficeDocKind.fromFileName("合同.pdf"))
        assertEquals(OfficeDocKind.CSV, OfficeDocKind.fromFileName("数据.csv"))
    }
}
