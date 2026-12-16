package io.celox.leitstand.files

import org.junit.Assert.assertEquals
import org.junit.Test

class FileTypesTest {
    private fun t(name: String, dir: Boolean = false) = FileTypes.of(name, dir)

    @Test fun foldersAreFoldersWhateverTheirName() {
        assertEquals(FileType.FOLDER, t("photos.png", dir = true))
        assertEquals(FileType.FOLDER, t("src", dir = true))
        assertEquals(FileType.GIT, t(".git", dir = true))
    }

    @Test fun mediaAndDocuments() {
        assertEquals(FileType.IMAGE, t("Foto.JPG"))
        assertEquals(FileType.VECTOR, t("logo.svg"))
        assertEquals(FileType.AUDIO, t("memo.m4a"))
        assertEquals(FileType.VIDEO, t("clip.mov"))
        assertEquals(FileType.PDF, t("Rechnung.pdf"))
        assertEquals(FileType.TABLE, t("zahlen.xlsx"))
        assertEquals(FileType.TABLE, t("export.csv"))
        assertEquals(FileType.SLIDES, t("talk.pptx"))
        assertEquals(FileType.DOCUMENT, t("brief.docx"))
        assertEquals(FileType.MODEL_3D, t("halter.stl"))
    }

    @Test fun codeIsSplitByWhatItIs() {
        assertEquals(FileType.CODE, t("Main.kt"))
        assertEquals(FileType.SHELL, t("deploy.sh"))
        assertEquals(FileType.JAVASCRIPT, t("app.tsx"))
        assertEquals(FileType.JAVASCRIPT, t("types.d.ts"))
        assertEquals(FileType.HTML, t("index.html"))
        assertEquals(FileType.CSS, t("site.scss"))
        assertEquals(FileType.DATA, t("site.json"))
        assertEquals(FileType.DATA, t("config.yaml"))
        assertEquals(FileType.NOTEBOOK, t("analyse.ipynb"))
    }

    @Test fun wellKnownNamesBeatTheirExtension() {
        assertEquals(FileType.BUILD, t("package.json"))
        assertEquals(FileType.BUILD, t("Dockerfile"))
        assertEquals(FileType.BUILD, t("build.gradle.kts"))
        assertEquals(FileType.LOCK, t("package-lock.json"))
        assertEquals(FileType.LOCK, t("Cargo.lock"))
        assertEquals(FileType.GIT, t(".gitignore"))
        assertEquals(FileType.SHELL, t(".zshrc"))
        assertEquals(FileType.MARKDOWN, t("README"))
        assertEquals(FileType.MARKDOWN, t("README.de.md"))
        assertEquals(FileType.LICENSE, t("LICENSE"))
        assertEquals(FileType.LICENSE, t("LICENSE.md"))
        assertEquals(FileType.CHANGELOG, t("CHANGELOG.md"))
    }

    @Test fun secretsLookLikeSecrets() {
        assertEquals(FileType.KEY, t(".env"))
        assertEquals(FileType.KEY, t(".env.production"))
        assertEquals(FileType.KEY, t("id_ed25519"))
        assertEquals(FileType.KEY, t("id_ed25519.pub"))
        assertEquals(FileType.KEY, t("server.key"))
        assertEquals(FileType.KEY, t("authorized_keys"))
    }

    @Test fun archivesAndPackagesByTheirLastPart() {
        assertEquals(FileType.ARCHIVE, t("backup.tar.gz"))
        assertEquals(FileType.ARCHIVE, t("release.zip"))
        assertEquals(FileType.ANDROID_PACKAGE, t("leitstand-v0.5.0.apk"))
        assertEquals(FileType.DISK_IMAGE, t("Installer.dmg"))
        assertEquals(FileType.DATABASE, t("leitstand.db"))
    }

    @Test fun unknownStaysOther() {
        assertEquals(FileType.OTHER, t("blob"))
        assertEquals(FileType.OTHER, t("daten.xyz"))
        assertEquals(FileType.OTHER, t(""))
        assertEquals(FileType.OTHER, t("."))
    }
}
