package za.kilowatch.ultimatefilemanager.security

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * UFMStandard glass dialogs (Mobile & Android TV) for in-place encryption, decryption,
 * and Settings passkey management.
 */
object InPlaceCryptoDialogs {

    fun startEncryptFlow(
        context: Context,
        scope: CoroutineScope,
        files: List<File>,
        onRefresh: () -> Unit
    ) {
        val eligible = files.filter { it.isDirectory || !UfmFileCrypto.isEncryptedFileName(it.name) }
        if (eligible.isEmpty()) {
            Toast.makeText(context, R.string.ufm_crypto_nothing_to_encrypt, Toast.LENGTH_SHORT).show()
            return
        }

        if (!UfmPasskeyManager.hasPasskey(context)) {
            showPasskeySetupDialog(context) {
                showEncryptOptionsAndRun(context, scope, files, onRefresh)
            }
        } else {
            showEncryptOptionsAndRun(context, scope, files, onRefresh)
        }
    }

    fun startDecryptFlow(
        context: Context,
        scope: CoroutineScope,
        files: List<File>,
        onRefresh: () -> Unit
    ) {
        val eligible = files.filter { !it.isDirectory && UfmFileCrypto.isEncryptedFileName(it.name) }
        if (eligible.isEmpty()) {
            Toast.makeText(context, R.string.ufm_crypto_nothing_to_decrypt, Toast.LENGTH_SHORT).show()
            return
        }

        showDecryptPromptDialog(
            context = context,
            isSingleTap = false,
            titleText = context.getString(R.string.ufm_crypto_decrypt_multi_title)
        ) { passphrase, deleteEncryptedAfter ->
            runBatchDecrypt(context, scope, files, passphrase, deleteEncryptedAfter, onRefresh)
        }
    }

    fun showSingleTapDecryptDialog(
        context: Context,
        scope: CoroutineScope,
        encFile: File,
        onOpenDecryptedTemp: (File) -> Unit,
        onRefresh: () -> Unit
    ) {
        showDecryptPromptDialog(
            context = context,
            isSingleTap = true,
            titleText = encFile.name
        ) { passphrase, unencryptPermanently ->
            if (unencryptPermanently) {
                runBatchDecrypt(context, scope, listOf(encFile), passphrase, true, onRefresh)
            } else {
                val cancelled = AtomicBoolean(false)
                val progressUi = showProgressDialog(
                    context = context,
                    title = context.getString(R.string.ufm_crypto_progress_decrypting),
                    onCancel = { cancelled.set(true) }
                )
                progressUi.txtCurrentFile.text = encFile.name
                progressUi.txtItemCount.text = context.getString(R.string.ufm_crypto_progress_item_count, 1, 1)

                val job = scope.launch {
                    val result = try {
                        InPlaceCryptoManager.decryptSingleToTemp(
                            context = context,
                            encFile = encFile,
                            passphrase = passphrase,
                            onPercent = { pct ->
                                progressUi.postPercent(pct)
                            },
                            isCancelled = { cancelled.get() }
                        )
                    } finally {
                        passphrase.fill('\u0000')
                        withContext(NonCancellable + Dispatchers.Main.immediate) {
                            if (isContextAlive(context) && progressUi.dialog.isShowing) {
                                progressUi.dialog.dismiss()
                            }
                        }
                    }
                    withContext(Dispatchers.Main) {
                        if (!isContextAlive(context)) return@withContext
                        when {
                            result.cancelled -> {
                                Toast.makeText(context, R.string.ufm_crypto_cancelled, Toast.LENGTH_SHORT).show()
                            }
                            result.wrongPasskey -> {
                                Toast.makeText(context, R.string.ufm_crypto_wrong_passkey, Toast.LENGTH_LONG).show()
                                showSingleTapDecryptDialog(context, scope, encFile, onOpenDecryptedTemp, onRefresh)
                            }
                            result.errorMessage != null -> {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.ufm_crypto_failed, result.errorMessage),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            result.tempFile != null -> {
                                onOpenDecryptedTemp(result.tempFile)
                            }
                        }
                    }
                }
            }
        }
    }

    fun showSettingsPasskeyManager(context: Context, onChanged: () -> Unit) {
        if (!UfmPasskeyManager.hasPasskey(context)) {
            showPasskeySetupDialog(context) { onChanged() }
            return
        }

        val isTv = DeviceUtils.isTvDevice(context)
        val layoutRes = if (isTv) R.layout.dialog_ufm_passkey_tv else R.layout.dialog_ufm_passkey
        val view = LayoutInflater.from(context).inflate(layoutRes, null)

        val txtTitle = view.findViewById<TextView>(R.id.txtTitle)
        val tilCurrent = view.findViewById<TextInputLayout>(R.id.tilCurrentPasskey)
        val edtCurrent = view.findViewById<TextInputEditText>(R.id.edtCurrentPasskey)
        val tilNew = view.findViewById<TextInputLayout>(R.id.tilNewPasskey)
        val edtNew = view.findViewById<TextInputEditText>(R.id.edtNewPasskey)
        val tilConfirm = view.findViewById<TextInputLayout>(R.id.tilConfirmPasskey)
        val edtConfirm = view.findViewById<TextInputEditText>(R.id.edtConfirmPasskey)
        val btnPrimary = view.findViewById<MaterialButton>(R.id.btnPrimary)
        val btnSecondary = view.findViewById<MaterialButton>(R.id.btnSecondary)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancel)

        txtTitle.setText(R.string.ufm_crypto_passkey_manage_title)
        tilCurrent.visibility = View.VISIBLE
        tilNew.hint = context.getString(R.string.ufm_crypto_new_passkey_hint)
        btnPrimary.setText(R.string.ufm_crypto_btn_replace)
        btnSecondary.visibility = View.VISIBLE
        btnSecondary.setText(R.string.ufm_crypto_btn_remove)

        val dialog = createGlassDialog(context, view)
        val uiScope = resolveUiScope(context)

        btnPrimary.setOnClickListener {
            tilCurrent.error = null
            tilNew.error = null
            tilConfirm.error = null

            val cur = readCharsFromEditable(edtCurrent.text)
            val next = readCharsFromEditable(edtNew.text)
            val conf = readCharsFromEditable(edtConfirm.text)

            if (!UfmPasskeyManager.isValidLength(next)) {
                cur.fill('\u0000'); next.fill('\u0000'); conf.fill('\u0000')
                tilNew.error = context.getString(R.string.ufm_crypto_passkey_too_short)
                return@setOnClickListener
            }
            if (!next.contentEquals(conf)) {
                cur.fill('\u0000'); next.fill('\u0000'); conf.fill('\u0000')
                tilConfirm.error = context.getString(R.string.ufm_crypto_passkey_mismatch)
                return@setOnClickListener
            }
            conf.fill('\u0000')

            btnPrimary.isEnabled = false
            btnSecondary.isEnabled = false
            val job = uiScope.launch {
                val replaced = try {
                    withContext(Dispatchers.Default) {
                        UfmPasskeyManager.replacePasskey(context, cur, next)
                    }
                } finally {
                    cur.fill('\u0000')
                    next.fill('\u0000')
                }
                if (!isContextAlive(context) || !dialog.isShowing) return@launch
                btnPrimary.isEnabled = true
                btnSecondary.isEnabled = true
                if (!replaced) {
                    tilCurrent.error = context.getString(R.string.ufm_crypto_current_passkey_incorrect)
                } else {
                    Toast.makeText(context, R.string.ufm_crypto_passkey_replaced, Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    onChanged()
                }
            }
            job.invokeOnCompletion { cur.fill('\u0000'); next.fill('\u0000') }
        }

        btnSecondary.setOnClickListener {
            tilCurrent.error = null
            val cur = readCharsFromEditable(edtCurrent.text)
            if (cur.isEmpty()) {
                dialog.dismiss()
                showVerifyAndRemovePasskeyDialog(context, onChanged)
                return@setOnClickListener
            }
            btnPrimary.isEnabled = false
            btnSecondary.isEnabled = false
            val job = uiScope.launch {
                val removed = try {
                    withContext(Dispatchers.Default) {
                        UfmPasskeyManager.removePasskey(context, cur)
                    }
                } finally {
                    cur.fill('\u0000')
                }
                if (!isContextAlive(context) || !dialog.isShowing) return@launch
                btnPrimary.isEnabled = true
                btnSecondary.isEnabled = true
                if (!removed) {
                    tilCurrent.error = context.getString(R.string.ufm_crypto_current_passkey_incorrect)
                } else {
                    Toast.makeText(context, R.string.ufm_crypto_passkey_removed, Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    onChanged()
                }
            }
            job.invokeOnCompletion { cur.fill('\u0000') }
        }

        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showVerifyAndRemovePasskeyDialog(context: Context, onChanged: () -> Unit) {
        val isTv = DeviceUtils.isTvDevice(context)
        val layoutRes = if (isTv) R.layout.dialog_ufm_passkey_tv else R.layout.dialog_ufm_passkey
        val view = LayoutInflater.from(context).inflate(layoutRes, null)

        val txtTitle = view.findViewById<TextView>(R.id.txtTitle)
        val tilCurrent = view.findViewById<TextInputLayout>(R.id.tilCurrentPasskey)
        val edtCurrent = view.findViewById<TextInputEditText>(R.id.edtCurrentPasskey)
        val tilNew = view.findViewById<TextInputLayout>(R.id.tilNewPasskey)
        val tilConfirm = view.findViewById<TextInputLayout>(R.id.tilConfirmPasskey)
        val btnPrimary = view.findViewById<MaterialButton>(R.id.btnPrimary)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancel)

        txtTitle.setText(R.string.ufm_crypto_passkey_remove_title)
        tilCurrent.visibility = View.VISIBLE
        tilNew.visibility = View.GONE
        tilConfirm.visibility = View.GONE
        btnPrimary.setText(R.string.ufm_crypto_btn_remove)

        val dialog = createGlassDialog(context, view)
        val uiScope = resolveUiScope(context)

        btnPrimary.setOnClickListener {
            tilCurrent.error = null
            val cur = readCharsFromEditable(edtCurrent.text)
            btnPrimary.isEnabled = false
            val job = uiScope.launch {
                val removed = try {
                    withContext(Dispatchers.Default) {
                        UfmPasskeyManager.removePasskey(context, cur)
                    }
                } finally {
                    cur.fill('\u0000')
                }
                if (!isContextAlive(context) || !dialog.isShowing) return@launch
                btnPrimary.isEnabled = true
                if (!removed) {
                    tilCurrent.error = context.getString(R.string.ufm_crypto_current_passkey_incorrect)
                } else {
                    Toast.makeText(context, R.string.ufm_crypto_passkey_removed, Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    onChanged()
                }
            }
            job.invokeOnCompletion { cur.fill('\u0000') }
        }

        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
        edtCurrent.requestFocus()
    }

    private fun showPasskeySetupDialog(context: Context, onSaved: () -> Unit) {
        val isTv = DeviceUtils.isTvDevice(context)
        val layoutRes = if (isTv) R.layout.dialog_ufm_passkey_tv else R.layout.dialog_ufm_passkey
        val view = LayoutInflater.from(context).inflate(layoutRes, null)

        val tilNew = view.findViewById<TextInputLayout>(R.id.tilNewPasskey)
        val edtNew = view.findViewById<TextInputEditText>(R.id.edtNewPasskey)
        val tilConfirm = view.findViewById<TextInputLayout>(R.id.tilConfirmPasskey)
        val edtConfirm = view.findViewById<TextInputEditText>(R.id.edtConfirmPasskey)
        val btnPrimary = view.findViewById<MaterialButton>(R.id.btnPrimary)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancel)

        val dialog = createGlassDialog(context, view)
        val uiScope = resolveUiScope(context)

        btnPrimary.setOnClickListener {
            tilNew.error = null
            tilConfirm.error = null
            val pass = readCharsFromEditable(edtNew.text)
            val conf = readCharsFromEditable(edtConfirm.text)
            if (!UfmPasskeyManager.isValidLength(pass)) {
                pass.fill('\u0000'); conf.fill('\u0000')
                tilNew.error = context.getString(R.string.ufm_crypto_passkey_too_short)
                return@setOnClickListener
            }
            if (!pass.contentEquals(conf)) {
                pass.fill('\u0000'); conf.fill('\u0000')
                tilConfirm.error = context.getString(R.string.ufm_crypto_passkey_mismatch)
                return@setOnClickListener
            }
            conf.fill('\u0000')

            btnPrimary.isEnabled = false
            val job = uiScope.launch {
                val saved = try {
                    withContext(Dispatchers.Default) {
                        UfmPasskeyManager.setPasskey(context, pass)
                    }
                } finally {
                    pass.fill('\u0000')
                }
                if (!isContextAlive(context) || !dialog.isShowing) return@launch
                btnPrimary.isEnabled = true
                if (saved) {
                    Toast.makeText(context, R.string.ufm_crypto_passkey_saved, Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    onSaved()
                } else {
                    Toast.makeText(context, R.string.error_generic, Toast.LENGTH_SHORT).show()
                }
            }
            job.invokeOnCompletion { pass.fill('\u0000') }
        }

        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showEncryptOptionsAndRun(
        context: Context,
        scope: CoroutineScope,
        files: List<File>,
        onRefresh: () -> Unit
    ) {
        val isTv = DeviceUtils.isTvDevice(context)
        val layoutRes = if (isTv) R.layout.dialog_ufm_encrypt_options_tv else R.layout.dialog_ufm_encrypt_options
        val view = LayoutInflater.from(context).inflate(layoutRes, null)

        val txtSubtitle = view.findViewById<TextView>(R.id.txtSubtitle)
        val layoutFolderMode = view.findViewById<LinearLayout>(R.id.layoutFolderModeSection)
        val cardZip = view.findViewById<LinearLayout>(R.id.cardModeZipEncrypt)
        val cardIndividual = view.findViewById<LinearLayout>(R.id.cardModeIndividual)
        val imgCheckZip = view.findViewById<ImageView>(R.id.imgCheckZip)
        val imgCheckIndividual = view.findViewById<ImageView>(R.id.imgCheckIndividual)
        val cardDelete = view.findViewById<LinearLayout>(R.id.cardDeleteOriginals)
        val chkDelete = view.findViewById<android.widget.CompoundButton>(R.id.chkDeleteOriginals)
        val btnEncrypt = view.findViewById<MaterialButton>(R.id.btnEncrypt)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancel)

        val hasFolders = files.any { it.isDirectory }
        layoutFolderMode.visibility = if (hasFolders) View.VISIBLE else View.GONE
        txtSubtitle.text = if (files.size == 1) files[0].name else "${files.size} items"

        var selectedMode = InPlaceCryptoManager.FolderEncryptMode.ZIP_AND_ENCRYPT
        fun updateModeSelection() {
            val isZip = selectedMode == InPlaceCryptoManager.FolderEncryptMode.ZIP_AND_ENCRYPT
            cardZip.isSelected = isZip
            cardIndividual.isSelected = !isZip
            imgCheckZip.visibility = if (isZip) View.VISIBLE else View.INVISIBLE
            imgCheckIndividual.visibility = if (!isZip) View.VISIBLE else View.INVISIBLE
        }
        updateModeSelection()

        cardZip.setOnClickListener {
            selectedMode = InPlaceCryptoManager.FolderEncryptMode.ZIP_AND_ENCRYPT
            updateModeSelection()
        }
        cardIndividual.setOnClickListener {
            selectedMode = InPlaceCryptoManager.FolderEncryptMode.ENCRYPT_INDIVIDUALLY
            updateModeSelection()
        }

        chkDelete.isChecked = true
        cardDelete.isSelected = true
        cardDelete.setOnClickListener {
            val next = !chkDelete.isChecked
            chkDelete.isChecked = next
            cardDelete.isSelected = next
        }

        val dialog = createGlassDialog(context, view)

        btnEncrypt.setOnClickListener {
            val passphrase = UfmPasskeyManager.getPasskey(context)
            if (passphrase == null) {
                dialog.dismiss()
                showPasskeySetupDialog(context) {
                    showEncryptOptionsAndRun(context, scope, files, onRefresh)
                }
                return@setOnClickListener
            }

            val deleteOriginals = chkDelete.isChecked
            dialog.dismiss()

            val cancelled = AtomicBoolean(false)
            val progressUi = showProgressDialog(
                context = context,
                title = context.getString(R.string.ufm_crypto_progress_encrypting),
                onCancel = { cancelled.set(true) }
            )

            val job = scope.launch {
                val result = try {
                    InPlaceCryptoManager.encryptSelection(
                        context = context,
                        files = files,
                        folderMode = selectedMode,
                        deleteOriginals = deleteOriginals,
                        passphrase = passphrase,
                        progress = object : InPlaceCryptoManager.ProgressCallback {
                            override fun onProgress(itemIndex: Int, totalItems: Int, currentName: String, percent: Int) {
                                progressUi.postUpdate(context, itemIndex, totalItems, currentName, percent)
                            }

                            override fun isCancelled(): Boolean = cancelled.get()
                        }
                    )
                } finally {
                    passphrase.fill('\u0000')
                    withContext(NonCancellable + Dispatchers.Main.immediate) {
                        if (isContextAlive(context) && progressUi.dialog.isShowing) {
                            progressUi.dialog.dismiss()
                        }
                    }
                }

                withContext(Dispatchers.Main) {
                    if (!isContextAlive(context)) return@withContext
                    when {
                        result.cancelled -> Toast.makeText(context, R.string.ufm_crypto_cancelled, Toast.LENGTH_SHORT).show()
                        result.errorMessage != null -> Toast.makeText(
                            context,
                            context.getString(R.string.ufm_crypto_failed, result.errorMessage),
                            Toast.LENGTH_LONG
                        ).show()
                        result.skippedCount > 0 -> Toast.makeText(
                            context,
                            context.getString(R.string.ufm_crypto_done_encrypted_skipped, result.processedCount, result.skippedCount),
                            Toast.LENGTH_SHORT
                        ).show()
                        else -> Toast.makeText(
                            context,
                            context.getString(R.string.ufm_crypto_done_encrypted, result.processedCount),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    onRefresh()
                }
            }
        }

        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showDecryptPromptDialog(
        context: Context,
        isSingleTap: Boolean,
        titleText: String,
        onConfirm: (passphrase: CharArray, unencryptOrDeleteEncrypted: Boolean) -> Unit
    ) {
        val isTv = DeviceUtils.isTvDevice(context)
        val layoutRes = if (isTv) R.layout.dialog_ufm_decrypt_prompt_tv else R.layout.dialog_ufm_decrypt_prompt
        val view = LayoutInflater.from(context).inflate(layoutRes, null)

        val txtTitle = view.findViewById<TextView>(R.id.txtTitle)
        val txtSubtitle = view.findViewById<TextView>(R.id.txtSubtitle)
        val tilPasskey = view.findViewById<TextInputLayout>(R.id.tilDecryptPasskey)
        val edtPasskey = view.findViewById<TextInputEditText>(R.id.edtDecryptPasskey)
        val cardUnencrypt = view.findViewById<LinearLayout>(R.id.cardUnencryptOption)
        val chkUnencrypt = view.findViewById<android.widget.CompoundButton>(R.id.chkUnencrypt)
        val txtUnencryptLabel = view.findViewById<TextView>(R.id.txtUnencryptLabel)
        val btnDecrypt = view.findViewById<MaterialButton>(R.id.btnDecrypt)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancel)

        txtTitle.text = titleText
        // Never pre-fill the passkey on decrypt
        txtSubtitle.visibility = View.VISIBLE

        if (isSingleTap) {
            chkUnencrypt.isChecked = false
            cardUnencrypt.isSelected = false
            txtUnencryptLabel.setText(R.string.ufm_crypto_unencrypt_permanently)
            btnDecrypt.setText(R.string.ufm_crypto_btn_open)
        } else {
            chkUnencrypt.isChecked = true
            cardUnencrypt.isSelected = true
            txtUnencryptLabel.setText(R.string.ufm_crypto_delete_encrypted_after)
            btnDecrypt.setText(R.string.ufm_crypto_btn_decrypt)
        }

        cardUnencrypt.setOnClickListener {
            val next = !chkUnencrypt.isChecked
            chkUnencrypt.isChecked = next
            cardUnencrypt.isSelected = next
            if (isSingleTap) {
                btnDecrypt.setText(if (next) R.string.ufm_crypto_btn_decrypt else R.string.ufm_crypto_btn_open)
            }
        }

        val dialog = createGlassDialog(context, view)

        btnDecrypt.setOnClickListener {
            tilPasskey.error = null
            val pass = edtPasskey.text?.toString()?.toCharArray() ?: CharArray(0)
            if (pass.isEmpty()) {
                pass.fill('\u0000')
                tilPasskey.error = context.getString(R.string.ufm_crypto_passkey_too_short)
                return@setOnClickListener
            }
            val flag = chkUnencrypt.isChecked
            dialog.dismiss()
            onConfirm(pass, flag)
        }

        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun runBatchDecrypt(
        context: Context,
        scope: CoroutineScope,
        files: List<File>,
        passphrase: CharArray,
        deleteEncryptedAfter: Boolean,
        onRefresh: () -> Unit
    ) {
        val cancelled = AtomicBoolean(false)
        val progressUi = showProgressDialog(
            context = context,
            title = context.getString(R.string.ufm_crypto_progress_decrypting),
            onCancel = { cancelled.set(true) }
        )

        val job = scope.launch {
            val result = try {
                InPlaceCryptoManager.decryptSelection(
                    context = context,
                    files = files,
                    passphrase = passphrase,
                    deleteEncryptedAfter = deleteEncryptedAfter,
                    progress = object : InPlaceCryptoManager.ProgressCallback {
                        override fun onProgress(itemIndex: Int, totalItems: Int, currentName: String, percent: Int) {
                            progressUi.postUpdate(context, itemIndex, totalItems, currentName, percent)
                        }

                        override fun isCancelled(): Boolean = cancelled.get()
                    }
                )
            } finally {
                passphrase.fill('\u0000')
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    if (isContextAlive(context) && progressUi.dialog.isShowing) {
                        progressUi.dialog.dismiss()
                    }
                }
            }

            withContext(Dispatchers.Main) {
                if (!isContextAlive(context)) return@withContext
                when {
                    result.cancelled -> Toast.makeText(context, R.string.ufm_crypto_cancelled, Toast.LENGTH_SHORT).show()
                    result.wrongPasskey -> {
                        Toast.makeText(context, R.string.ufm_crypto_wrong_passkey, Toast.LENGTH_LONG).show()
                        startDecryptFlow(context, scope, files, onRefresh)
                    }
                    result.errorMessage != null -> Toast.makeText(
                        context,
                        context.getString(R.string.ufm_crypto_failed, result.errorMessage),
                        Toast.LENGTH_LONG
                    ).show()
                    result.skippedCount > 0 -> Toast.makeText(
                        context,
                        context.getString(R.string.ufm_crypto_done_decrypted_skipped, result.processedCount, result.skippedCount),
                        Toast.LENGTH_SHORT
                    ).show()
                    else -> Toast.makeText(
                        context,
                        context.getString(R.string.ufm_crypto_done_decrypted, result.processedCount),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                onRefresh()
            }
        }
    }

    private class ProgressUi(
        val dialog: AlertDialog,
        val txtCurrentFile: TextView,
        val txtItemCount: TextView,
        val progressBar: ProgressBar
    ) {
        private var lastPercent = -1
        private var lastIndex = -1
        private var lastName = ""
        private var lastPostMs = 0L

        @Synchronized
        fun postPercent(percent: Int) {
            val clamped = percent.coerceIn(0, 100)
            val now = System.currentTimeMillis()
            if (clamped <= lastPercent && clamped != 0) return
            if (clamped != 0 && clamped != 100 && now - lastPostMs < 100L) return
            lastPercent = clamped
            lastPostMs = now
            progressBar.post {
                if (dialog.isShowing) progressBar.progress = clamped
            }
        }

        @Synchronized
        fun postUpdate(context: Context, itemIndex: Int, totalItems: Int, currentName: String, percent: Int) {
            val clamped = if (totalItems > 1) maxOf(percent.coerceIn(0, 100), lastPercent.coerceAtLeast(0)) else percent.coerceIn(0, 100)
            val now = System.currentTimeMillis()
            if (clamped == lastPercent && itemIndex == lastIndex && currentName == lastName) return
            if (clamped != 0 && clamped != 100 && itemIndex == lastIndex && now - lastPostMs < 100L) return
            lastPercent = clamped
            lastIndex = itemIndex
            lastName = currentName
            lastPostMs = now
            progressBar.post {
                if (!dialog.isShowing) return@post
                txtCurrentFile.text = currentName
                progressBar.progress = clamped
                txtItemCount.text = context.getString(
                    R.string.ufm_crypto_progress_item_count,
                    itemIndex,
                    totalItems
                )
            }
        }
    }

    private fun readCharsFromEditable(editable: android.text.Editable?): CharArray {
        if (editable == null || editable.isEmpty()) return CharArray(0)
        return CharArray(editable.length) { editable[it] }
    }

    private fun resolveUiScope(context: Context): CoroutineScope {
        var cur: Context? = context
        while (cur is ContextWrapper) {
            if (cur is LifecycleOwner) return cur.lifecycleScope
            cur = cur.baseContext
        }
        return if (cur is LifecycleOwner) cur.lifecycleScope else CoroutineScope(Dispatchers.Main.immediate)
    }

    private fun showProgressDialog(
        context: Context,
        title: String,
        onCancel: () -> Unit
    ): ProgressUi {
        val isTv = DeviceUtils.isTvDevice(context)
        val layoutRes = if (isTv) R.layout.dialog_ufm_crypto_progress_tv else R.layout.dialog_ufm_crypto_progress
        val view = LayoutInflater.from(context).inflate(layoutRes, null)
        view.findViewById<TextView>(R.id.txtProgressTitle).text = title
        val txtCurrent = view.findViewById<TextView>(R.id.txtCurrentFile)
        val txtCount = view.findViewById<TextView>(R.id.txtItemCount)
        val progressBar = view.findViewById<ProgressBar>(R.id.progressBar)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancel)

        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(view)
            .setCancelable(false)
            .create()
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnCancel.setOnClickListener {
            btnCancel.isEnabled = false
            onCancel()
        }
        return ProgressUi(dialog, txtCurrent, txtCount, progressBar)
    }

    private fun createGlassDialog(context: Context, view: View): AlertDialog {
        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(view)
            .setCancelable(true)
            .create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        return dialog
    }

    private fun isContextAlive(context: Context): Boolean {
        var cur: Context? = context
        while (cur is ContextWrapper) {
            if (cur is Activity) {
                return !cur.isFinishing && !cur.isDestroyed
            }
            cur = cur.baseContext
        }
        return true
    }
}
