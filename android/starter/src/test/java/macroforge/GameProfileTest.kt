package macroforge


import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The game profile (game.yaml), baked into the app and read from the macro pack. */
class GameProfileTest {
    private val repo = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "starter/game.yaml").isFile }

    @Test fun theAppIsBuiltWithTheRepoProfile() {
        assertEquals(GameProfile.parse(File(repo, "starter/game.yaml").readText()), GameProfile.current)
    }

    @Test fun theRepoProfileIsComplete() {
        val p = GameProfile.current
        for (v in listOf(p.name, p.appName, p.tagline, p.about, p.packageName, p.activity, p.repo)) assertTrue(v.isNotEmpty())
        assertTrue(p.purchaseWords.isNotEmpty() && p.premiumWords.isNotEmpty())
        assertTrue(p.groups.any { it.id == "custom" } && p.groups.any { it.id == "other" })
    }

    @Test fun missingValuesAreEmpty() {
        val p = GameProfile.parse("name: Other Game\npackage: com.example.game\n")
        assertEquals("Other Game", p.name)
        assertEquals("com.example.game", p.packageName)
        assertEquals("", p.activity)
        assertTrue(p.purchaseWords.isEmpty() && p.groups.isEmpty())
    }

    @Test fun wordsAreLowercase() {
        assertEquals(listOf("gems"), GameProfile.parse("safety: {premium_words: [Gems]}").premiumWords)
        assertEquals(listOf("gems"), GameProfile.parse("safety: {premium_words: [Gems]}").guardedWords)
        assertEquals(listOf("gem"), GameProfile.parse("safety: {premium_words: [Coins], guarded_words: [Gem]}").guardedWords)
    }

    @Test fun groupsComeFromTheProfile() {
        assertEquals(GameProfile.current.groups.map { it.id }, Groups.ALL.map { it.id })
    }

    @Test fun claudeIsToldAboutTheProfilesGame() {
        val p = GameProfile.parse(File(repo, "starter/game.yaml").readText().replace(GameProfile.current.name, "Some Game"))
        val text = ClaudePrompt.connector(1024, 461, p)
        assertTrue(text.startsWith("These tools control Some Game, a mobile game"))
        assertTrue(p.claude.howToWork.all { "- $it" in text })
    }

    @Test fun recordingDefaultsWhenTheProfileHasNone() {
        val r = GameProfile.parse("name: Other Game\n").recording
        assertEquals(500L, r.frameMs)
        assertTrue(r.matchesText("Obtained a gem x1"))
        assertTrue(r.matchesMap("Area Map"))
        assertTrue(!r.matchesText("Attack"))
    }

    @Test fun recordingFieldsComeFromTheProfile() {
        val r = GameProfile.parse("recording: {frame_ms: 300, text: ['^got '], map_views: []}\n").recording
        assertEquals(300L, r.frameMs)
        assertTrue(r.matchesText("Got a key"))
        assertTrue(!r.matchesText("Obtained a gem"))
        assertTrue(!r.matchesMap("Area Map"))
        // a broken pattern is skipped, the others still work
        assertTrue(GameProfile.parse("recording: {text: ['(', 'ok']}\n").recording.matchesText("ok"))
    }

    @Test fun mapViewTemplatesComeFromTheProfile() {
        assertTrue(GameProfile.parse("recording: {map_view_templates: [area_map_corner]}\n").recording.mapViewTemplates == listOf("area_map_corner"))
        assertTrue(GameProfile.parse("name: x\n").recording.mapViewTemplates.isEmpty())
    }

    @Test fun pairingNameHasNoSpacesAndDefaultsToAppName() {
        assertEquals("Starter-App", GameProfile.parse("app_name: Starter App\n").pairingName)
        assertEquals("My-Pair", GameProfile.parse("app_name: Starter App\nadb_name: My  Pair\n").pairingName)
        assertEquals("A-B-C", GameProfile.adbDeviceName(" A\u00A0B & C "))
        assertEquals("Starter-App", GameProfile.parse("adb_name: Starter-App\n").pairingName)
        assertEquals("macroforge", GameProfile.parse("name: x\n").pairingName)
    }
}
