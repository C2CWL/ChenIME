# Protected ChenIME backups

New exports from Profile settings require an encryption password. Use a saved preset or enter a one-time password. Keep the password separately: the preset is device-only, changing it does not change existing archives, and it is not required to restore on a new device if you know the original password.

The portable dataset remains the Rime user directory and existing default preferences. This does not add the system clipboard, on-device private stores, or the password preset to exports. Previous plaintext ChenIME ZIP backups remain importable. New exports use `.chenbackup` and do not silently fall back to plaintext.

The v1 archive wraps the existing ZIP in authenticated, bounded AES-256-GCM records. A randomly salted PBKDF2-HMAC-SHA256 derivation uses 600,000 iterations. Recovery verifies the whole envelope before installing the staged files. The preset uses a separate Android Keystore AES-256-GCM key and a credential-protected file excluded from Android app backup and transfer.

Android 8.0 and newer normally provide the required password derivation. On older Android versions encrypted backup and restore are offered only if the runtime provides both required primitives; otherwise ChenIME explains the limitation and still imports valid legacy ZIPs. A Keystore preset additionally requires Android 6.0 or newer. No fallback to weaker algorithms or unencrypted export is attempted.
