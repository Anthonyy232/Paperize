package com.anthonyla.paperize

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RepoRulesTest {
    private val root = File("..")

    @Test
    fun `the foojay plugin sits on the one line F-Droid strips`() {
        val foojay = root.resolve("settings.gradle.kts").readLines().filter { "foojay" in it }
        assertEquals(1, foojay.size)
        assertTrue(foojay.single(), foojay.single().trim().matches(Regex("""id\("[\w.-]+"\) version "[\w.-]+"""")))
    }

    @Test
    fun `the store listing's privacy link lands on the site's policy`() {
        val listing = root.resolve("metadata/en-US/full_description.txt").readText()
        assertTrue("https://anthonyy232.github.io/Paperize/#privacy" in listing)
        assertTrue("id=\"privacy\"" in root.resolve("site/index.html").readText())
    }

    @Test
    fun `no database build falls back to wiping user data`() {
        val destructive = File("src/main").walk()
            .filter { it.extension == "kt" && "fallbackToDestructiveMigration" in it.readText() }
        assertEquals(emptyList<File>(), destructive.toList())
    }

    @Test
    fun `battery settings do not require an exemption permission`() {
        for (path in listOf("app/src/main/AndroidManifest.xml", "site/index.html")) {
            assertTrue(path, "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" !in root.resolve(path).readText())
        }
    }
}
