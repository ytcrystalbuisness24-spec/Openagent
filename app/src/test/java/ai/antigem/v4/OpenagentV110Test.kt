package ai.antigem.v4

import ai.antigem.data.plugins.MarketplaceInitializer
import ai.antigem.data.remote.AntiGemGuide
import ai.antigem.features.btw.BtwSideQuestionManager
import ai.antigem.v4.router.RoutedTier
import ai.antigem.v4.router.SmartModelRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OpenagentV110Test {

    @Test fun marketplaceInitializerCreatesDefaultConfigsAndMcpServers() {
        val tempHome = Files.createTempDirectory("openagent-mkt-test").toFile()
        try {
            MarketplaceInitializer.ensureCodexDefaults(tempHome)
            MarketplaceInitializer.ensureClaudeDefaults(tempHome)
            MarketplaceInitializer.ensureAgyDefaults(tempHome)
            MarketplaceInitializer.ensureDshDefaults(tempHome)

            val codexToml = File(tempHome, ".codex/config.toml").readText()
            assertTrue(codexToml.contains("[mcp_servers.openaiDeveloperDocs]"))
            assertTrue(codexToml.contains("[mcp_servers.github]"))
            assertTrue(codexToml.contains("[mcp_servers.context7]"))
            assertTrue(codexToml.contains("[mcp_servers.playwright]"))
            assertTrue(codexToml.contains("openai/plugins"))

            val claudeJson = File(tempHome, ".claude/marketplaces.json").readText()
            assertTrue(claudeJson.contains("anthropics/claude-plugins-official"))
            assertTrue(claudeJson.contains("ananddtyagi/cc-marketplace"))

            val agyJson = File(tempHome, ".gemini/config/marketplaces.json").readText()
            assertTrue(agyJson.contains("@antigravity-plugins-official"))
            assertTrue(agyJson.contains("sickn33/agentic-awesome-skills"))

            val dshPatch = File(tempHome, ".config/dsh/cordis.patch.yml").readText()
            assertTrue(dshPatch.contains("dsh-market/dsh-market"))
            assertTrue(dshPatch.contains("LKMeng2001/dsh-mcp-market"))
        } finally {
            tempHome.deleteRecursively()
        }
    }

    @Test fun btwParserExtractsInlineQuestionsCleanly() {
        assertEquals("what is this regex?", BtwSideQuestionManager.parseQuestion("/btw what is this regex?"))
        assertEquals("", BtwSideQuestionManager.parseQuestion("/btw"))
        assertNull(BtwSideQuestionManager.parseQuestion("/btwx not valid"))
        assertNull(BtwSideQuestionManager.parseQuestion("hello /btw inline"))
    }

    @Test fun smartModelRouterSelectsLocalVsCloudAppropriately() {
        val offline = SmartModelRouter.route("summarize this file", hasLocalModel = true, isNetworkConnected = false)
        assertEquals(RoutedTier.LOCAL_ON_DEVICE, offline.tier)

        val heavy = SmartModelRouter.route("refactor multi-file gradle build architecture", hasLocalModel = true, isNetworkConnected = true)
        assertEquals(RoutedTier.CLOUD_CLI_API, heavy.tier)
    }

    @Test fun openagentGuideCommandAliasWorksAlongsideLegacyCommand() {
        assertEquals("how do I connect pc?", AntiGemGuide.question("/openagent how do I connect pc?"))
        assertNotNull(AntiGemGuide.question("/antigem help"))
    }
}
