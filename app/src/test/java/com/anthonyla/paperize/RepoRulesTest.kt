package com.anthonyla.paperize

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RepoRulesTest {
    private val root = File("..")
    private val testInputs = Regex("""include\(([^)]*)\)""")
        .find(File("build.gradle.kts").readText())!!.groupValues[1]
        .split(",").map { it.trim().removeSurrounding("\"") }

    private fun yaml(dir: String) = File(root, dir).walk().filter { it.extension == "yml" }.sortedBy { it.path }.toList()

    private val workflows = yaml(".github/workflows")

    private val actions = yaml(".github/actions")

    private fun input(path: String): File {
        assertTrue("$path is read by these rules but is not an input of the test task", path in testInputs)
        return File(root, path)
    }

    @Test
    fun `the foojay plugin sits on the one line F-Droid strips`() {
        val foojay = input("settings.gradle.kts").readLines().filter { "foojay" in it }
        assertEquals(1, foojay.size)
        assertTrue(foojay.single(), foojay.single().trim().matches(Regex("""id\("[\w.-]+"\) version "[\w.-]+"""")))
    }

    @Test
    fun `the store listing's privacy link lands on the site's policy`() {
        val listing = input("metadata/en-US/full_description.txt").readText()
        assertTrue("https://anthonyy232.github.io/Paperize/#privacy" in listing)
        assertTrue("id=\"privacy\"" in input("site/index.html").readText())
    }

    @Test
    fun `no database build falls back to wiping user data`() {
        val destructive = File("src/main").walk()
            .filter { it.extension == "kt" && "fallbackToDestructiveMigration" in it.readText() }
        assertEquals(emptyList<File>(), destructive.toList())
    }

    @Test
    fun `the lint baseline holds only the battery exemption`() {
        val ids = Regex("""<issue\s+id="(\w+)"""").findAll(input("app/lint-baseline.xml").readText()).map { it.groupValues[1] }
        assertEquals(listOf("BatteryLife"), ids.toList())
    }

    @Test
    fun `the only markdown is the readme, the agent notes and GitHub's own files`() {
        assertTrue("**/*.md" in testInputs)
        val markdown = root.walkTopDown()
            .onEnter { it == root || it.name == ".github" || (!it.name.startsWith(".") && it.name != "build") }
            .filter { it.extension == "md" }
            .map { it.relativeTo(root).invariantSeparatorsPath }
        assertEquals(
            setOf(".github/pull_request_template.md", "AGENTS.md", "README.md", "SECURITY.md"),
            markdown.toSet()
        )
    }

    @Test
    fun `only the change lock holds the wallpaper controller`() {
        val holders = File("src/main").walk()
            .filter { it.extension == "kt" && Regex("""\w+\s*:\s*WallpaperController\b""").containsMatchIn(it.readText()) }
            .map { it.name }
        assertEquals(listOf("WallpaperChangeLock.kt"), holders.toList())
    }

    @Test
    fun `only AppData opens the database and settings, so the reset runs first`() {
        val openers = File("src/main").walk()
            .filter { it.extension == "kt" && Regex("""databaseBuilder|dataStoreFactory|preferencesDataStore\b""", RegexOption.IGNORE_CASE).containsMatchIn(it.readText()) }
            .map { it.name }
        assertEquals(listOf("AppData.kt"), openers.toList())
    }

    @Test
    fun `every action is pinned to a commit with its full version beside it`() {
        assertTrue(actions.isNotEmpty())
        val uses = (workflows + actions).flatMap { file ->
            Regex("""uses:.*""").findAll(file.readText()).map { "${file.relativeTo(root).invariantSeparatorsPath}: ${it.value.trim()}" }.toList()
        }
        val loose = uses.filterNot {
            Regex("""uses:\s*([\w.-]+/[\w./-]+@[0-9a-f]{40} # v\d+\.\d+\.\d+|\./\.github/actions/[\w-]+)$""").containsMatchIn(it)
        }
        assertEquals(emptyList<String>(), loose)
    }

    @Test
    fun `every workflow job has a timeout`() {
        val missing = workflows.flatMap { file ->
            val jobs = file.readText().substringAfter("\njobs:\n").split(Regex("""\n(?=  [\w-]+:\n)"""))
            jobs.filterNot { "timeout-minutes:" in it }.map { "${file.name}: ${it.lineSequence().first().trim()}" }
        }
        assertEquals(emptyList<String>(), missing)
    }
}
