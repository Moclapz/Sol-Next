// Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
// Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).

package ai.sol.next

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class SolNextManifestAndPurityTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"

    @Test
    fun allManifestComponentsExistAndZeroSecretsRemain() {
        val manifest = File("src/main/AndroidManifest.xml")
        assertTrue("Manifest missing: ${manifest.absolutePath}", manifest.isFile)
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(manifest)

        val names = listOf("application", "activity", "service", "receiver").flatMap { tag ->
            val nodes = doc.getElementsByTagName(tag)
            (0 until nodes.length).map { (nodes.item(it) as Element).getAttributeNS(androidNs, "name") }
        }
        assertTrue(names.size >= 8)
        for (n in names) {
            val fqcn = if (n.startsWith(".")) "ai.sol.next$n" else n
            assertTrue("Missing class $fqcn", runCatching { Class.forName(fqcn, false, javaClass.classLoader) }.isSuccess)
        }

        // Strict security check: zero hardcoded plaintext API keys in open-source main sources.
        val roots = listOf(File("src/main"), File("../sol-core/src/main"), File("../rust/sol-kernel/src"))
        for (root in roots) {
            if (!root.isDirectory) continue
            root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "rs", "xml") }.forEach { f ->
                val txt = f.readText(Charsets.UTF_8)
                assertTrue("Hardcoded secret leaked into ${f.path}", !Regex("sk-[A-Za-z0-9]{24,}").containsMatchIn(txt))
            }
        }
    }
}
