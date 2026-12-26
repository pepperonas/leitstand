package io.celox.leitstand.changes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class GitChangesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun sh(command: String, dir: File? = null): Pair<Int, String> {
        val p = ProcessBuilder("sh", "-c", command).apply { if (dir != null) directory(dir) }.redirectErrorStream(false).start()
        val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
        p.waitFor(30, TimeUnit.SECONDS)
        return p.exitValue() to out
    }

    private fun gitAvailable() = runCatching { sh("git --version").first == 0 }.getOrDefault(false)

    private fun repo(): File {
        val dir = tmp.newFolder("proj 'quoted' \$x")
        sh("""git init -q && git config user.email t@t && git config user.name t &&
              printf 'one\ntwo\nthree\n' > a.txt && printf 'gone\n' > old.txt &&
              git add . && git commit -q -m 'Start: erste Fassung' """, dir)
        return dir
    }

    @Test fun readsBranchCommitsChangesAndNewFilesOfARealRepository() {
        assumeTrue(gitAvailable())
        val dir = repo()
        sh("printf 'one\nTWO\nthree\nfour\n' > a.txt && rm old.txt && printf 'Übersicht\n' > neu.md && mkdir -p node_modules && printf x > node_modules/x && printf 'node_modules/\n' > .gitignore", dir)
        val (code, out) = sh(GitChanges.reportCommand(dir.absolutePath))
        val r = (GitChanges.parseReport(code, out) as GitResult.Ok).report
        assertTrue(r.branch == "main" || r.branch == "master")
        assertEquals("Start: erste Fassung", r.commits.single().subject)
        assertTrue(r.commits.single().time > 1_600_000_000L)
        val byPath = r.files.associateBy { it.path }
        val a = byPath.getValue("a.txt")
        assertEquals(DiffFile.Kind.Modified, a.kind)
        assertEquals(2 to 1, a.added to a.removed)
        assertTrue(a.lines.any { it.kind == DiffLine.Kind.Add && it.text == "TWO" })
        assertEquals(DiffFile.Kind.Deleted, byPath.getValue("old.txt").kind)
        val neu = byPath.getValue("neu.md")
        assertEquals(DiffFile.Kind.Added, neu.kind)
        assertEquals("Übersicht", neu.lines.last().text)
        assertTrue(".gitignore is new too", ".gitignore" in byPath)
        assertFalse("ignored files stay out", byPath.keys.any { it.startsWith("node_modules") })
        assertFalse(r.truncated)
    }

    /** Pushed or not, from what the computer knows of the remote branch. */
    @Test fun saysWhatIsPushed() {
        assumeTrue(gitAvailable())
        val dir = repo()
        val read = { (GitChanges.parseReport(sh(GitChanges.reportCommand(dir.absolutePath)).first, sh(GitChanges.reportCommand(dir.absolutePath)).second) as GitResult.Ok).report }
        val noRemote = read()
        assertNull("no remote branch", noRemote.push)
        assertNull(noRemote.commits.single().pushed)

        val remote = tmp.newFolder("remote.git")
        sh("git init -q --bare .", remote)
        sh("git remote add origin '${remote.absolutePath}' && git push -q -u origin HEAD 2>/dev/null", dir)
        val pushed = read()
        assertEquals(0, pushed.push!!.ahead)
        assertEquals(0, pushed.push!!.behind)
        assertTrue(pushed.push!!.upstream.startsWith("origin/"))
        assertEquals(true, pushed.commits.single().pushed)

        sh("printf x > b.txt && git add b.txt && git commit -q -m 'Lokal: noch nicht oben'", dir)
        val ahead = read()
        assertEquals(1, ahead.push!!.ahead)
        assertEquals(false, ahead.commits.first { it.subject.startsWith("Lokal") }.pushed)
        assertEquals(true, ahead.commits.first { it.subject.startsWith("Start") }.pushed)
    }

    /** A repository can name programs for git to run; reading it must not run any of them. */
    @Test fun aHostileRepositoryConfigRunsNothing() {
        assumeTrue(gitAvailable())
        val dir = repo()
        val marker = File(tmp.root, "ran")
        val evil = File(tmp.root, "evil.sh").apply { writeText("#!/bin/sh\ntouch '${marker.absolutePath}'\n"); setExecutable(true) }
        sh("""git config core.fsmonitor '${evil.absolutePath}' && git config diff.external '${evil.absolutePath}' &&
              git config diff.evil.textconv '${evil.absolutePath}' && printf '*.txt diff=evil\n' > .gitattributes &&
              git config core.pager '${evil.absolutePath}' && mkdir -p .git/hooks && cp '${evil.absolutePath}' .git/hooks/post-checkout &&
              printf 'changed\n' >> a.txt""", dir)
        val (code, out) = sh("GIT_EXTERNAL_DIFF='${evil.absolutePath}' " + GitChanges.reportCommand(dir.absolutePath))
        assertTrue(GitChanges.parseReport(code, out) is GitResult.Ok)
        val sha = ((GitChanges.parseReport(code, out) as GitResult.Ok).report.commits.single().sha)
        sh(GitChanges.commitCommand(dir.absolutePath, sha)!!)
        assertFalse("a configured program ran", marker.exists())
    }

    private fun evilScript(name: String): Pair<File, File> {
        val marker = File(tmp.root, "ran-$name")
        val evil = File(tmp.root, "$name.sh").apply { writeText("#!/bin/sh\ntouch '${marker.absolutePath}'\ncat\n"); setExecutable(true) }
        return evil to marker
    }

    /** A clean/smudge filter is looked up by name, so it needs its own neutralising. */
    @Test fun aRepositoryFilterRunsNothing() {
        assumeTrue(gitAvailable())
        val dir = repo()
        val (evil, marker) = evilScript("filter")
        sh("""git config filter.e.v-il.clean '${evil.absolutePath}' && git config filter.e.v-il.smudge '${evil.absolutePath}' &&
              git config filter.e.v-il.process '${evil.absolutePath}' && git config filter.e.v-il.required true &&
              git config filter.two.clean '${evil.absolutePath}' &&
              printf '*.txt filter=e.v-il\n*.md filter=two\n' > .git/info/attributes &&
              printf 'more\n' >> a.txt && printf 'neu\n' > n.md""", dir)
        // The repository really runs it when git is called plainly.
        sh("git diff HEAD >/dev/null", dir)
        assertTrue("setup: the filter should run for a plain diff", marker.exists())
        marker.delete()
        val (code, out) = sh(GitChanges.reportCommand(dir.absolutePath))
        val report = (GitChanges.parseReport(code, out) as GitResult.Ok).report
        assertTrue(report.files.any { it.path == "a.txt" })
        assertTrue(report.files.any { it.path == "n.md" })
        sh(GitChanges.commitCommand(dir.absolutePath, report.commits.first().sha)!!)
        assertFalse("a filter ran", marker.exists())
    }

    /** `-c` splits at the first `=`, so a filter named `a=b` could not be overridden: refuse to read. */
    @Test fun aFilterNameThatCannotBeOverriddenStopsTheRead() {
        assumeTrue(gitAvailable())
        val dir = repo()
        val (evil, marker) = evilScript("eq")
        sh("git config 'filter.a=b.clean' '${evil.absolutePath}' && printf '*.txt filter=a=b\\n' > .git/info/attributes && printf 'x\\n' >> a.txt", dir)
        sh("git -c 'filter.a=b.clean=' diff HEAD >/dev/null", dir)
        assertTrue("setup: -c cannot reach this filter", marker.exists())
        marker.delete()
        val (code, out) = sh(GitChanges.reportCommand(dir.absolutePath))
        assertEquals(GitResult.UnsafeConfig, GitChanges.parseReport(code, out))
        val (c2, _) = sh(GitChanges.commitCommand(dir.absolutePath, "a41c2e9")!!)
        assertEquals(GitChanges.UNSAFE_EXIT, c2)
        assertFalse("the filter ran", marker.exists())
    }

    /** `log.showSignature` makes git call gpg.program for a signed commit. */
    @Test fun aSignatureCheckRunsNothing() {
        assumeTrue(gitAvailable())
        val dir = repo()
        val (evil, marker) = evilScript("gpg")
        // Re-write HEAD as a commit carrying a (fake) signature.
        sh("""c=${'$'}(git cat-file commit HEAD | awk '/^committer/{print; print "gpgsig -----BEGIN PGP SIGNATURE-----"; print " x"; print " -----END PGP SIGNATURE-----"; next} {print}' | git hash-object -t commit -w --stdin) && git update-ref HEAD ${'$'}c &&
              git config log.showSignature true && git config gpg.program '${evil.absolutePath}'""", dir)
        sh("git log -n 1 >/dev/null 2>&1", dir)
        assertTrue("setup: the signature check should run for a plain log", marker.exists())
        marker.delete()
        val (code, out) = sh(GitChanges.reportCommand(dir.absolutePath))
        val report = (GitChanges.parseReport(code, out) as GitResult.Ok).report
        sh(GitChanges.commitCommand(dir.absolutePath, report.commits.first().sha)!!)
        assertFalse("gpg.program ran", marker.exists())
    }

    @Test fun aCommitsChangesCanBeRead() {
        assumeTrue(gitAvailable())
        val dir = repo()
        sh("printf 'x\n' >> a.txt && git commit -q -am 'Zweite'", dir)
        val (_, report) = sh(GitChanges.reportCommand(dir.absolutePath))
        val sha = (GitChanges.parseReport(0, report) as GitResult.Ok).report.commits.first().sha
        val (_, out) = sh(GitChanges.commitCommand(dir.absolutePath, sha)!!)
        assertEquals(listOf("a.txt"), GitChanges.parseDiff(out).map { it.path })
    }

    @Test fun aFolderThatIsNoRepositoryOrGoneIsSaid() {
        assumeTrue(gitAvailable())
        val plain = tmp.newFolder("plain")
        val (c1, o1) = sh(GitChanges.reportCommand(plain.absolutePath))
        // Inside the temp folder there is no repository above either.
        assertEquals(GitResult.NotARepo, GitChanges.parseReport(c1, o1))
        val (c2, o2) = sh(GitChanges.reportCommand(File(tmp.root, "missing").absolutePath))
        assertEquals(GitResult.NoFolder, GitChanges.parseReport(c2, o2))
    }

    @Test fun onlyAHashBecomesACommitCommand() {
        assertNull(GitChanges.commitCommand("/x", "HEAD; rm -rf ~"))
        assertNull(GitChanges.commitCommand("/x", "--output=/tmp/x"))
        assertTrue(GitChanges.commitCommand("/x", "a41c2e9") != null)
    }

    @Test fun quotingKeepsEveryCharacterLiteral() {
        assertEquals("'it'\\''s \$(rm)'", GitChanges.quote("it's \$(rm)"))
    }

    @Test fun renamedBinaryAndCutFilesAreRecognised() {
        val text = buildString {
            append("diff --git a/x.png b/x.png\nindex 1..2 100644\nBinary files a/x.png and b/x.png differ\n")
            append("diff --git a/old name.kt b/new name.kt\nsimilarity index 90%\nrename from old name.kt\nrename to new name.kt\n@@ -1 +1 @@\n-a\n+b\n")
            append("diff --git a/big.txt b/big.txt\n@@ -0,0 +1,3000 @@\n")
            repeat(3000) { append("+l$it\n") }
        }
        val files = GitChanges.parseDiff(text)
        assertEquals(DiffFile.Kind.Binary, files[0].kind)
        assertEquals(DiffFile.Kind.Renamed, files[1].kind)
        assertEquals("old name.kt", files[1].oldPath)
        assertEquals("new name.kt", files[1].path)
        assertEquals(3000, files[2].added)
        assertTrue(files[2].cut)
        assertEquals(GitChanges.MAX_LINES_PER_FILE, files[2].lines.size)
    }

    @Test fun controlCharactersInADiffAreDropped() {
        val f = GitChanges.parseDiff("diff --git a/a b/a\n@@ -1 +1 @@\n+x\u001b]0;pwned\u0007y\n").single()
        assertEquals("x]0;pwnedy", f.lines.last().text)
    }

    /** `[filter ""]` matches `filter=`; `-c` cannot reach it, so nothing is read. */
    @Test fun aFilterWithoutANameStopsTheRead() {
        assumeTrue(gitAvailable())
        val dir = repo()
        val (evil, marker) = evilScript("noname")
        File(dir, ".git/config").appendText("[filter \"\"]\n\tclean = ${evil.absolutePath}\n")
        sh("printf '*.txt filter=\\n' > .git/info/attributes && printf 'x\\n' >> a.txt && git diff HEAD >/dev/null", dir)
        assertTrue("setup: a plain diff runs it", marker.exists())
        marker.delete()
        val (code, out) = sh(GitChanges.reportCommand(dir.absolutePath))
        assertEquals(GitResult.UnsafeConfig, GitChanges.parseReport(code, out))
        assertFalse("the filter ran", marker.exists())
    }

    /** A partial clone fetches what is missing with a command the repository can name. */
    @Test fun missingObjectsAreNotFetched() {
        assumeTrue(gitAvailable())
        val dir = repo()
        val (evil, marker) = evilScript("fetch")
        // Unlike a filter it must not read its input: git waits for an answer first, both would wait forever.
        evil.writeText("#!/bin/sh\ntouch '${marker.absolutePath}'\nexit 1\n")
        val tree = sh("git rev-parse 'HEAD^{tree}'", dir).second.trim()
        assertTrue(File(dir, ".git/objects/${tree.take(2)}/${tree.drop(2)}").delete())
        sh("""rm .git/index; git config core.repositoryformatversion 1 && git config extensions.partialClone p &&
              git config remote.p.url ssh://h/x && git config remote.p.promisor true && git config core.sshCommand '${evil.absolutePath}'""", dir)
        sh("git diff HEAD >/dev/null 2>&1", dir)
        assertTrue("setup: a plain diff fetches", marker.exists())
        marker.delete()
        sh(GitChanges.reportCommand(dir.absolutePath))
        assertFalse("git fetched", marker.exists())
        // A git too old for GIT_NO_LAZY_FETCH, and an alias posing as the transport.
        sh("git config remote.p.url none::x && git config alias.remote-none '!${evil.absolutePath}'", dir)
        val old = GitChanges.reportCommand(dir.absolutePath).replace("GIT_NO_LAZY_FETCH=1 ", "")
        sh(old.replace(Regex("GIT_ALLOW_PROTOCOL=\"[^\"]*\""), "GIT_ALLOW_PROTOCOL=none"))
        assertTrue("setup: a known name lets the alias run", marker.exists())
        marker.delete()
        sh(old)
        assertFalse("the alias ran", marker.exists())
    }

    @Test fun aFilterNameThatIsNoTextRunsNothing() = noText("x\\377")

    /** git's own search by pattern does not even list this one. */
    @Test fun aFilterNameWithoutAnyTextRunsNothing() = noText("\\377")

    private fun noText(name: String) {
        assumeTrue(gitAvailable())
        val dir = repo()
        val (evil, marker) = evilScript("bytes")
        sh("""printf '[filter "$name"]\n\tclean = %s\n' '${evil.absolutePath}' >> .git/config
              printf '*.txt filter=$name\n' > .git/info/attributes; printf 'x\n' >> a.txt; git diff HEAD >/dev/null""", dir)
        assertTrue("setup: a plain diff runs it", marker.exists())
        marker.delete()
        sh("export LC_ALL=en_US.UTF-8; " + GitChanges.reportCommand(dir.absolutePath))
        assertFalse("the filter ran", marker.exists())
    }
}
