# Release builds run without R8 for now (isMinifyEnabled = false). Before enabling it, verify the
# keep rules BouncyCastle and sshj need for their reflection (docs/entscheidungen.md, SSH).
# Room
-keep class * extends androidx.room.RoomDatabase { *; }
