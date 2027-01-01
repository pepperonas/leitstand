package io.celox.leitstand

/**
 * File names of everything that holds secret material. The backup rule files
 * (res/xml/data_extraction_rules.xml, res/xml/backup_rules.xml) exclude exactly these, and
 * ManifestTest checks that both stay in sync with this object.
 */
object StorageNames {
    /**
     * Room database; holds hosts, known host keys and the encrypted private keys. Its companion
     * files `-wal`, `-shm` and `-journal` are excluded from backups as well.
     */
    const val DATABASE = "leitstand.db"

    /** What the agents used, per day and project. Nothing secret, but project names: only the user's own export takes it along. */
    const val LEDGER = "ledger.db"

    /** Which computers get a copy of the backup, with their addresses. */
    const val BACKUP_PREFS = "leitstand_backup"

    /** Shared preferences of the key vault. */
    const val VAULT_PREFS = "leitstand_vault"

    /** Directory under filesDir reserved for the key vault. */
    const val VAULT_DIR = "vault"
}
