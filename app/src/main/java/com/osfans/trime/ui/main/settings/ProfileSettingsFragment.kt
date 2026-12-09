/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import com.c2cwl.chenime.R
import com.osfans.trime.core.FrostUpdateFetchResult
import com.osfans.trime.core.RimeResourceUpdater
import com.osfans.trime.core.data.BackupAuthenticationException
import com.osfans.trime.core.data.BackupPasswordStore
import com.osfans.trime.core.data.BackupProtection
import com.osfans.trime.core.data.DataManager
import com.osfans.trime.core.data.DataStorageMode
import com.osfans.trime.core.data.UserDataBackup
import com.osfans.trime.core.data.UserDataManager
import com.osfans.trime.data.dictionary.DictionaryEnhancement
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegate
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.ui.common.withLoadingDialog
import com.osfans.trime.ui.main.MainViewModel
import com.osfans.trime.util.ResourceUtils
import com.osfans.trime.util.addCategory
import com.osfans.trime.util.addPreference
import com.osfans.trime.util.buildDocumentsProviderIntent
import com.osfans.trime.util.customFormatTimeInDefault
import com.osfans.trime.util.setup
import com.osfans.trime.util.toast
import io.github.whiredplanck.storageaccess.StorageAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ProfileSettingsFragment : PaddingPreferenceFragment() {
    private val viewModel: MainViewModel by activityViewModels()
    private val prefs = AppPrefs.defaultInstance().profile
    private var dataStorageMode by prefs.dataStorageMode
    private val externalRimeDir by prefs.externalRimeTreeUri
    private val backgroundSyncEnable = prefs.periodicBackgroundSync
    private val lastSyncTime by prefs.lastBackgroundSyncTime
    private val lastSyncStatus by prefs.lastBackgroundSyncStatus

    /** Set while the picker runs as part of switching the storage mode to external sync. */
    private var pendingExternalSyncSetup = false

    private val onBackgroundSyncEnable = PreferenceDelegate.OnChangeListener<Boolean> { _, v ->
        editSyncIntervalPreference.isEnabled = v
    }

    private val onSyncIntervalChange =
        PreferenceDelegate.OnChangeListener<Int> { _, _ ->
            if (backgroundSyncEnable.getValue()) {
                viewModel.restartBackgroundSyncWork.value = true
            }
        }

    private val onDataPathChange = PreferenceDelegate.OnChangeListener<String> { _, _ ->
        updateDataPathSummary()
    }

    private val onStorageModeChange =
        PreferenceDelegate.OnChangeListener<DataStorageMode> { _, _ ->
            updateStorageModeUi()
        }

    private lateinit var dataStorageModePreference: ListPreference
    private lateinit var dataPathPreference: Preference
    private lateinit var clearDictionaryImportPreference: Preference

    private lateinit var editSyncIntervalPreference: EditTextIntPreference

    private val storageAccess = StorageAccess(this)

    private var backupInProgress = false
    private var pendingExportPassword: CharArray? = null

    private val exportBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val password = pendingExportPassword.also { pendingExportPassword = null }
        if (uri == null) {
            password?.fill('\u0000')
        } else if (password != null) {
            runBackup(uri, importing = false, password)
        } else {
            // If the process was recreated while the document picker was open, ask again
            // rather than retaining the selected password in a saved instance state.
            chooseBackupPassword(importing = false) { runBackup(uri, importing = false, it) }
        }
    }

    private val importBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::prepareBackupImport)
    }

    private val importDictionary = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { picked ->
            val ctx = requireContext()
            lifecycleScope.launch {
                try {
                    withLoadingDialog(ctx) {
                        val text =
                            withContext(Dispatchers.IO) {
                                ctx.contentResolver.openInputStream(picked)?.bufferedReader()?.use { it.readText() }
                                    ?: error("无法读取文件")
                            }
                        DictionaryEnhancement.saveImport(text)
                        DictionaryEnhancement.apply(
                            ctx,
                            viewModel.rime,
                            prefs.dictionaryEnhancement.getValue(),
                            DictionaryEnhancement.decode(prefs.dictionaryCategories.getValue()),
                        )
                    }
                    ctx.toast(R.string.dict_import_success)
                } catch (_: Exception) {
                    ctx.toast(R.string.dict_import_failed)
                } finally {
                    updateDictionaryImportVisibility()
                }
            }
        }
    }

    private fun updateDictionaryImportVisibility() {
        if (::clearDictionaryImportPreference.isInitialized) {
            clearDictionaryImportPreference.isVisible =
                UserDataManager.userDataDir.resolve(DictionaryEnhancement.IMPORT_FILE).isFile
        }
    }

    private fun applyDictionary(enabled: Boolean? = null) {
        val ctx = requireContext()
        if (enabled != null) prefs.dictionaryEnhancement.setValue(enabled)
        lifecycleScope.launch {
            try {
                withLoadingDialog(ctx) {
                    DictionaryEnhancement.apply(
                        ctx,
                        viewModel.rime,
                        prefs.dictionaryEnhancement.getValue(),
                        DictionaryEnhancement.decode(prefs.dictionaryCategories.getValue()),
                    )
                }
            } catch (_: Exception) {
                ctx.toast(R.string.dict_apply_failed)
            }
        }
    }

    private fun prepareBackupImport(uri: Uri) {
        if (backupInProgress) return
        val ctx = requireContext()
        lifecycleScope.launch {
            val protected = try {
                withContext(Dispatchers.IO) {
                    requireNotNull(ctx.contentResolver.openInputStream(uri)).buffered().use(BackupProtection::isProtected)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ctx.toast(R.string.import_user_data_failure)
                return@launch
            }
            if (protected) {
                chooseBackupPassword(importing = true) { runBackup(uri, importing = true, it) }
            } else {
                runBackup(uri, importing = true, password = null)
            }
        }
    }

    private fun chooseBackupPassword(importing: Boolean, onPassword: (CharArray) -> Unit) {
        val ctx = requireContext()
        lifecycleScope.launch {
            val supported = withContext(Dispatchers.IO) { BackupProtection.available() }
            if (!supported) {
                ctx.toast(R.string.backup_crypto_unavailable)
                return@launch
            }

            fun manualPassword() = ctx.promptForBackupPassword(
                title = if (importing) R.string.backup_restore_password else R.string.backup_new_password,
                message = if (importing) R.string.backup_restore_password_hint else R.string.backup_new_password_hint,
                newPassword = !importing,
                onPassword = onPassword,
            )

            val hasPreset = try {
                withContext(Dispatchers.IO) {
                    BackupPasswordStore.read(ctx)?.let { secret ->
                        secret.fill('\u0000')
                        true
                    } ?: false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ctx.toast(R.string.backup_preset_unavailable)
                false
            }
            if (!hasPreset) {
                manualPassword()
                return@launch
            }
            AlertDialog.Builder(ctx)
                .setTitle(if (importing) R.string.backup_restore_password else R.string.backup_new_password)
                .setItems(arrayOf(getString(R.string.backup_use_preset), getString(R.string.backup_use_manual))) { _, option ->
                    if (option == 0) {
                        lifecycleScope.launch {
                            try {
                                val secret = withContext(Dispatchers.IO) { BackupPasswordStore.read(ctx) }
                                if (secret == null) manualPassword() else onPassword(secret)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                ctx.toast(R.string.backup_preset_unavailable)
                                manualPassword()
                            }
                        }
                    } else {
                        manualPassword()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun manageBackupPassword() {
        val ctx = requireContext()
        if (!BackupPasswordStore.available) {
            ctx.toast(R.string.backup_preset_unavailable)
            return
        }
        AlertDialog.Builder(ctx)
            .setTitle(R.string.backup_preset)
            .setMessage(R.string.backup_preset_hint)
            .setPositiveButton(R.string.backup_preset_set) { _, _ ->
                ctx.promptForBackupPassword(
                    R.string.backup_preset_set,
                    R.string.backup_new_password_hint,
                    newPassword = true,
                ) { password ->
                    lifecycleScope.launch {
                        try {
                            withContext(Dispatchers.IO) { BackupPasswordStore.save(ctx, password) }
                            ctx.toast(R.string.backup_preset_saved)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            ctx.toast(R.string.backup_preset_unavailable)
                        } finally {
                            password.fill('\u0000')
                        }
                    }
                }
            }
            .setNeutralButton(R.string.backup_preset_clear) { _, _ ->
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { BackupPasswordStore.clear(ctx) }
                        ctx.toast(R.string.backup_preset_cleared)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        ctx.toast(R.string.backup_preset_unavailable)
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun runBackup(uri: Uri, importing: Boolean, password: CharArray?) {
        if (backupInProgress) {
            password?.fill('\u0000')
            return
        }
        backupInProgress = true
        val ctx = requireContext()
        lifecycleScope.launch {
            try {
                withLoadingDialog(ctx) {
                    withContext(Dispatchers.IO) {
                        viewModel.rime.runOnReady {
                            if (importing) {
                                requireNotNull(ctx.contentResolver.openInputStream(uri)).use {
                                    UserDataBackup.restore(this, it, password)
                                }
                            } else {
                                val secret = requireNotNull(password)
                                require(secret.isNotEmpty() && BackupProtection.available())
                                requireNotNull(ctx.contentResolver.openOutputStream(uri, "wt")).use {
                                    UserDataBackup.export(this, it, secret)
                                }
                            }
                        }
                    }
                }
                ctx.toast(if (importing) R.string.import_user_data_success else R.string.export_user_data_success)
                if (importing) {
                    AdvancedSettingsFragment.showAppIcon(ctx, AppPrefs.defaultInstance().advanced.showAppIcon.getValue())
                    requireActivity().recreate()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: BackupAuthenticationException) {
                ctx.toast(R.string.backup_auth_failed)
                ctx.promptForBackupPassword(
                    R.string.backup_restore_password,
                    R.string.backup_restore_password_hint,
                    newPassword = false,
                ) { runBackup(uri, importing = true, it) }
            } catch (_: Exception) {
                ctx.toast(if (importing) R.string.import_user_data_failure else R.string.export_user_data_failure)
            } finally {
                password?.fill('\u0000')
                backupInProgress = false
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs.periodicBackgroundSync.registerOnChangeListener(onBackgroundSyncEnable)
        prefs.periodicBackgroundSyncInterval.registerOnChangeListener(onSyncIntervalChange)
        prefs.externalRimeTreeUri.registerOnChangeListener(onDataPathChange)
        prefs.dataStorageMode.registerOnChangeListener(onStorageModeChange)
    }

    private fun provideDataPathSummary(): String? {
        if (externalRimeDir.isEmpty()) return null
        val dirUri = Uri.parse(externalRimeDir)
        val docId = DocumentsContract.getTreeDocumentId(dirUri)
        return if (docId.contains(':')) {
            val (volume, rel) = docId.split(':', limit = 2)
            when (volume) {
                "raw" -> rel
                "primary" -> "/$rel"
                else -> "/storage/$volume/$rel"
            }
        } else {
            docId
        }.removePrefix("/storage/emulated/0")
    }

    private fun updateDataPathSummary() {
        dataPathPreference.summary = provideDataPathSummary()
    }

    private fun updateStorageModeUi() {
        dataStorageModePreference.value = dataStorageMode.name
        dataPathPreference.isEnabled = dataStorageMode == DataStorageMode.EXTERNAL_SYNC
    }

    private fun pickDataPath() {
        lifecycleScope.launch {
            val picked = storageAccess.pickDirectory()
            if (picked == null) {
                // Cancelling the picker never nags: the current folder stays as it is, and a
                // storage mode switch the user did not finish setting up is undone silently.
                if (pendingExternalSyncSetup) {
                    pendingExternalSyncSetup = false
                    cancelExternalSyncSetup()
                }
                return@launch
            }
            val ctx = requireContext()
            val externalSyncSetup = pendingExternalSyncSetup
            pendingExternalSyncSetup = false
            lifecycleScope.launch {
                withLoadingDialog(ctx) {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            UserDataManager.persistTreeUri(picked.uri)
                            viewModel.rime.runOnReady { deploy() }
                        }
                    }.onSuccess {
                        updateDataPathSummary()
                        ctx.toast(R.string.setup__data_path_imported)
                    }.onFailure {
                        if (externalSyncSetup) {
                            fallbackToAppStorage()
                        } else {
                            // Keep the picked folder: it stays the user's choice, and a folder
                            // that keeps failing makes the deploy path fall back on its own.
                            updateDataPathSummary()
                            ctx.toast(R.string.setup__data_path_import_failed)
                        }
                    }
                }
            }
        }
    }

    private fun promptSelectAnotherDirectory() {
        AlertDialog
            .Builder(requireContext())
            .setMessage(R.string.select_another_directory_to_sync)
            .setPositiveButton(R.string.select_another_directory) { _, _ ->
                // The current folder stays in place until the user picks another one.
                pickDataPath()
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun promptExternalSyncFolderSelection() {
        val ctx = requireContext()
        AlertDialog
            .Builder(ctx)
            .setMessage(R.string.external_sync_select_folder_message)
            .setPositiveButton(R.string.setup__select_data_path) { _, _ ->
                pendingExternalSyncSetup = true
                pickDataPath()
            }.setNegativeButton(android.R.string.cancel) { _, _ ->
                cancelExternalSyncSetup()
            }.setOnCancelListener {
                cancelExternalSyncSetup()
            }.show()
    }

    /** Falls back to app-specific storage when the user gives up on choosing a folder. */
    private fun cancelExternalSyncSetup() {
        prefs.dataStorageMode.setValue(DataStorageMode.APP_STORAGE)
        updateStorageModeUi()
        updateDictionaryImportVisibility()
    }

    private fun fallbackToAppStorage() {
        prefs.dataStorageMode.setValue(DataStorageMode.APP_STORAGE)
        updateStorageModeUi()
        updateDataPathSummary()
        AlertDialog
            .Builder(requireContext())
            .setMessage(R.string.external_sync_fallback_app_storage)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        val ctx = requireContext()
        preferenceScreen = preferenceManager.createPreferenceScreen(ctx).apply {
            addCategory(R.string.settings_section_rime_typing) {
                isIconSpaceReserved = false
                addPreference(
                    SwitchPreferenceCompat(ctx).apply {
                        key = AppPrefs.Profile.PINYIN_CORRECTION
                        isIconSpaceReserved = false
                        setTitle(R.string.pinyin_correction)
                        setSummary(R.string.pinyin_correction_summary)
                        setDefaultValue(false)
                        setOnPreferenceChangeListener { _, value ->
                            val oldValue = prefs.pinyinCorrection.getValue()
                            isEnabled = false
                            lifecycleScope.launch {
                                try {
                                    withLoadingDialog(ctx) {
                                        prefs.pinyinCorrection.setValue(value as Boolean)
                                        viewModel.rime.runOnReady { deploy() }
                                    }
                                    isChecked = value as Boolean
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    prefs.pinyinCorrection.setValue(oldValue)
                                    isChecked = oldValue
                                    ctx.toast(R.string.pinyin_correction_failed)
                                } finally {
                                    isEnabled = true
                                }
                            }
                            false
                        }
                    },
                )
                addPreference(R.string.custom_phrases) {
                    com.osfans.trime.data.phrase.CustomPhraseDialogs.list(ctx, lifecycleScope, viewModel.rime)
                }
            }
            addCategory(R.string.settings_section_rime_dictionary) {
                isIconSpaceReserved = false
                addPreference(
                    SwitchPreferenceCompat(ctx).apply {
                        key = AppPrefs.Profile.DICTIONARY_ENHANCEMENT
                        isIconSpaceReserved = false
                        setTitle(R.string.dict_enhancement)
                        setSummary(R.string.dict_enhancement_summary)
                        setDefaultValue(false)
                        setOnPreferenceChangeListener { _, value ->
                            val enabled = value as Boolean
                            isEnabled = false
                            lifecycleScope.launch {
                                try {
                                    withLoadingDialog(ctx) {
                                        prefs.dictionaryEnhancement.setValue(enabled)
                                        DictionaryEnhancement.apply(
                                            ctx,
                                            viewModel.rime,
                                            enabled,
                                            DictionaryEnhancement.decode(prefs.dictionaryCategories.getValue()),
                                        )
                                    }
                                    isChecked = enabled
                                } catch (_: Exception) {
                                    ctx.toast(R.string.dict_apply_failed)
                                } finally {
                                    isEnabled = true
                                }
                            }
                            false
                        }
                    },
                )
                addPreference(R.string.dict_categories, R.string.dict_categories_summary) {
                    val selected =
                        DictionaryEnhancement.decode(prefs.dictionaryCategories.getValue()).toMutableSet()
                    val categories = DictionaryEnhancement.categories
                    val checked =
                        BooleanArray(categories.size) { categories[it].id in selected }
                    AlertDialog
                        .Builder(ctx)
                        .setTitle(R.string.dict_categories)
                        .setMultiChoiceItems(
                            categories.map { ctx.getString(it.labelRes) }.toTypedArray(),
                            checked,
                        ) { _, which, isChecked ->
                            val id = categories[which].id
                            if (isChecked) selected.add(id) else selected.remove(id)
                        }.setPositiveButton(android.R.string.ok) { _, _ ->
                            prefs.dictionaryCategories.setValue(DictionaryEnhancement.encode(selected))
                            applyDictionary()
                        }.setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                addPreference(R.string.dict_import, R.string.dict_import_summary) {
                    importDictionary.launch(arrayOf("text/plain", "text/*", "application/octet-stream"))
                }
                addPreference(
                    Preference(ctx).apply {
                        clearDictionaryImportPreference = this
                        setup(getString(R.string.dict_clear_import), getString(R.string.dict_clear_import_summary)) {
                            lifecycleScope.launch {
                                try {
                                    withLoadingDialog(ctx) {
                                        DictionaryEnhancement.clearImport()
                                        DictionaryEnhancement.apply(
                                            ctx,
                                            viewModel.rime,
                                            prefs.dictionaryEnhancement.getValue(),
                                            DictionaryEnhancement.decode(prefs.dictionaryCategories.getValue()),
                                        )
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    ctx.toast(R.string.dict_apply_failed)
                                } finally {
                                    updateDictionaryImportVisibility()
                                }
                            }
                        }
                    },
                )
            }
            addCategory(R.string.storage) {
                isIconSpaceReserved = false
                val storageModes = DataStorageMode.entries
                addPreference(
                    ListPreference(ctx).apply {
                        dataStorageModePreference = this
                        key = AppPrefs.Profile.DATA_STORAGE_MODE
                        isIconSpaceReserved = false
                        setTitle(R.string.data_storage_mode)
                        entries = storageModes.map { getString(it.stringRes) }.toTypedArray()
                        entryValues = storageModes.map { it.name }.toTypedArray()
                        value = dataStorageMode.name
                        summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                        setOnPreferenceChangeListener { _, newValue ->
                            val oldMode = prefs.dataStorageMode.getValue()
                            val mode =
                                DataStorageMode.valueOf(newValue as String)
                            prefs.dataStorageMode.setValue(mode)
                            if (
                                oldMode == DataStorageMode.APP_STORAGE &&
                                mode == DataStorageMode.EXTERNAL_SYNC &&
                                !UserDataManager.hasExternalAccess()
                            ) {
                                promptExternalSyncFolderSelection()
                            } else if (
                                oldMode == DataStorageMode.EXTERNAL_SYNC &&
                                mode == DataStorageMode.APP_STORAGE
                            ) {
                                // The picked folder and its grant are kept, so switching back to
                                // external sync does not ask the user to pick it again.
                                updateDataPathSummary()
                            }
                            true
                        }
                    },
                )
                addPreference(
                    Preference(ctx).apply {
                        dataPathPreference = this
                        key = AppPrefs.Profile.EXTERNAL_RIME_TREE_URI
                        isIconSpaceReserved = false
                        setTitle(R.string.user_data_dir)
                        summary = provideDataPathSummary()
                        setOnPreferenceClickListener {
                            promptSelectAnotherDirectory()
                            true
                        }
                    },
                )
            }
            addCategory(R.string.synchronization) {
                isIconSpaceReserved = false
                addPreference(R.string.backup_preset, R.string.backup_preset_summary) {
                    if (!backupInProgress) manageBackupPassword()
                }
                addPreference(R.string.export_user_data, R.string.backup_encrypted_export_summary) {
                    if (!backupInProgress) {
                        chooseBackupPassword(importing = false) { password ->
                            pendingExportPassword?.fill('\u0000')
                            pendingExportPassword = password
                            val date = SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(Date())
                            exportBackup.launch("chenime-backup_$date.chenbackup")
                        }
                    }
                }
                addPreference(R.string.import_user_data) {
                    if (!backupInProgress) {
                        AlertDialog.Builder(ctx)
                            .setTitle(R.string.import_user_data)
                            .setMessage(R.string.import_user_data_confirm)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(android.R.string.ok) { _, _ ->
                                importBackup.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                            }.show()
                    }
                }
                addPreference(R.string.sync_user_data_immediately) {
                    lifecycleScope.launch {
                        withLoadingDialog(ctx) {
                            runCatching {
                                viewModel.rime.runOnReady { syncUserData() }
                            }.onSuccess { success ->
                                ctx.toast(
                                    when {
                                        !success -> R.string.sync_user_data_failure

                                        UserDataManager.useExternalSync() ->
                                            R.string.sync_user_data_success_external

                                        else -> R.string.sync_user_data_success
                                    },
                                )
                            }.onFailure {
                                ctx.toast(R.string.sync_user_data_failure)
                            }
                        }
                    }
                }
                addPreference(
                    SwitchPreferenceCompat(ctx).apply {
                        key = AppPrefs.Profile.PERIODIC_BACKGROUND_SYNC
                        isIconSpaceReserved = false
                        setTitle(R.string.periodic_background_sync)
                        setDefaultValue(false)
                        summaryProvider = Preference.SummaryProvider<SwitchPreferenceCompat> {
                            if (backgroundSyncEnable.getValue()) {
                                val lastTime: String
                                val lastStatus: String
                                if (lastSyncTime != 0L) {
                                    lastTime = customFormatTimeInDefault("yyyy-MM-dd HH:mm", lastSyncTime)
                                    lastStatus = getString(if (lastSyncStatus) R.string.success else R.string.failure)
                                } else {
                                    lastTime = "N/A"
                                    lastStatus = "N/A"
                                }
                                getString(
                                    R.string.periodic_background_sync_status,
                                    lastTime,
                                    lastStatus,
                                )
                            } else {
                                ""
                            }
                        }
                    },
                )
                addPreference(
                    EditTextIntPreference(ctx).apply {
                        editSyncIntervalPreference = this
                        key = AppPrefs.Profile.PERIODIC_BACKGROUND_SYNC_INTERVAL
                        isIconSpaceReserved = false
                        setTitle(R.string.periodic_background_sync_interval)
                        min = 15
                        setDefaultValue(30)
                        summaryProvider = EditTextIntPreference.SimpleSummaryProvider
                        isEnabled = backgroundSyncEnable.getValue()
                    },
                )
            }
            addCategory(R.string.frost_update_category) {
                isIconSpaceReserved = false
                val statusPreference =
                    Preference(ctx).apply {
                        isIconSpaceReserved = false
                        setTitle(R.string.frost_update_check_now)
                        summary = RimeResourceUpdater.statusSummary(ctx)
                        setOnPreferenceClickListener { _ ->
                            lifecycleScope.launch {
                                withLoadingDialog(ctx) {
                                    RimeResourceUpdater.recordChecking(ctx)
                                    summary = RimeResourceUpdater.statusSummary(ctx)
                                    var downloadingRecorded = false
                                    runCatching {
                                        val result =
                                            RimeResourceUpdater.fetch(ctx) { message ->
                                                if (!downloadingRecorded && "下载" in message) {
                                                    downloadingRecorded = true
                                                    RimeResourceUpdater.recordDownloading(ctx)
                                                }
                                            }
                                        when (result) {
                                            FrostUpdateFetchResult.UpToDate -> {
                                                RimeResourceUpdater.recordUpToDate(ctx)
                                                ctx.toast(R.string.frost_update_status_up_to_date)
                                            }

                                            is FrostUpdateFetchResult.Staged -> {
                                                result.update.use { update ->
                                                    viewModel.rime.runOnReady {
                                                        withUserDataClosed {
                                                            RimeResourceUpdater.apply(ctx, update)
                                                        }
                                                        deploy()
                                                    }
                                                }
                                                ctx.toast(
                                                    ctx.getString(
                                                        R.string.frost_update_status_success,
                                                        result.update.manifest.version,
                                                    ),
                                                )
                                            }
                                        }
                                    }.onFailure {
                                        if (it is CancellationException) throw it
                                        RimeResourceUpdater.recordFailure(ctx, it)
                                        ctx.toast(it)
                                    }
                                    summary = RimeResourceUpdater.statusSummary(ctx)
                                }
                            }
                            true
                        }
                    }
                addPreference(statusPreference)
            }
            addCategory(R.string.maintenance) {
                key = "rime_maintenance_section"
                isIconSpaceReserved = false
                // Keep raw file access and reset available without presenting them as daily settings.
                initialExpandedChildrenCount = 0
                addPreference(
                    title = getString(R.string.browse_app_data_dir),
                    summary = DataManager.userDataDir.absolutePath,
                ) {
                    runCatching {
                        ctx.startActivity(buildDocumentsProviderIntent())
                    }.onFailure {
                        ctx.toast(R.string.browse_app_data_dir_failed)
                    }
                }
                addPreference(R.string.reset, R.string.reset_hint) {
                    val items = ctx.assets.list("shared") ?: return@addPreference
                    val checked = BooleanArray(items.size) { false }
                    AlertDialog
                        .Builder(ctx)
                        .setTitle(R.string.reset)
                        .setMultiChoiceItems(items, checked) { _, id, isChecked ->
                            checked[id] = isChecked
                        }.setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(android.R.string.ok) { _, _ ->
                            lifecycleScope.launch {
                                var res = true
                                withLoadingDialog(ctx) {
                                    withContext(Dispatchers.IO) {
                                        res =
                                            items
                                                .filterIndexed { index, _ -> checked[index] }
                                                .fold(true) { acc, asset ->
                                                    val destPath =
                                                        DataManager.sharedDataDir.resolve(asset).absolutePath
                                                    ResourceUtils
                                                        .copyFile("shared/$asset", destPath)
                                                        .fold({ acc and true }, { acc and false })
                                                }
                                    }
                                }
                                ctx.toast((if (res) R.string.reset_success else R.string.reset_failure))
                            }
                        }.show()
                }
            }
        }
        updateStorageModeUi()
    }

    override fun onDestroy() {
        pendingExportPassword?.fill('\u0000')
        pendingExportPassword = null
        super.onDestroy()
        prefs.periodicBackgroundSync.unregisterOnChangeListener(onBackgroundSyncEnable)
        prefs.periodicBackgroundSyncInterval.unregisterOnChangeListener(onSyncIntervalChange)
        prefs.externalRimeTreeUri.unregisterOnChangeListener(onDataPathChange)
        prefs.dataStorageMode.unregisterOnChangeListener(onStorageModeChange)
    }

    override fun onResume() {
        super.onResume()
        updateStorageModeUi()
        updateDictionaryImportVisibility()
        val ctx = requireContext()
        if (UserDataManager.useExternalSync() && !UserDataManager.hasExternalAccess()) {
            ctx.toast(R.string.data_path_permission_revoked)
        }
    }
}
