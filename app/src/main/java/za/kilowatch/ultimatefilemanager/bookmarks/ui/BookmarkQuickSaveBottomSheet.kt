package za.kilowatch.ultimatefilemanager.bookmarks.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.bookmarks.db.BookmarkContentType
import za.kilowatch.ultimatefilemanager.bookmarks.db.BookmarkEntity
import za.kilowatch.ultimatefilemanager.bookmarks.db.BookmarkGroupEntity
import za.kilowatch.ultimatefilemanager.bookmarks.db.BookmarkRepository
import za.kilowatch.ultimatefilemanager.bookmarks.util.BookmarkFileCloner
import za.kilowatch.ultimatefilemanager.bookmarks.util.BookmarkMetadataScraper
import za.kilowatch.ultimatefilemanager.bookmarks.util.BookmarkShareClassifier
import za.kilowatch.ultimatefilemanager.bookmarks.util.BookmarkShareKind
import za.kilowatch.ultimatefilemanager.bookmarks.util.ShareClassification
import java.io.File
import java.util.UUID

class BookmarkQuickSaveBottomSheet : BottomSheetDialogFragment() {

    private var sourcePackage: String? = null
    private var sourceAppName: String = "App"
    private var sharedUrl: String? = null
    private var sharedText: String? = null
    private var sharedUris: List<Uri> = emptyList()
    private var initialTitle: String? = null
    private var shareAction: String? = null
    private var shareMimeType: String? = null

    private var onFinishedListener: (() -> Unit)? = null

    private lateinit var imgSourceApp: ImageView
    private lateinit var txtSourceApp: TextView
    private lateinit var layoutDuplicateNotice: LinearLayout
    private lateinit var editTitle: TextInputEditText
    private lateinit var spinnerGroup: Spinner
    private lateinit var editNotes: TextInputEditText
    private lateinit var btnSaveBookmark: MaterialButton
    private lateinit var btnCancel: MaterialButton

    private var availableGroups: List<BookmarkGroupEntity> = emptyList()
    private var selectedGroup: BookmarkGroupEntity? = null

    override fun getTheme(): Int = R.style.UFM_Dialog

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.bottom_sheet_bookmark_quick_save, container, false)
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    override fun onDismiss(dialog: android.content.DialogInterface) {
        super.onDismiss(dialog)
        onFinishedListener?.invoke()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        imgSourceApp = view.findViewById(R.id.imgSourceApp)
        txtSourceApp = view.findViewById(R.id.txtSourceApp)
        layoutDuplicateNotice = view.findViewById(R.id.layoutDuplicateNotice)
        editTitle = view.findViewById(R.id.editTitle)
        spinnerGroup = view.findViewById(R.id.spinnerGroup)
        editNotes = view.findViewById(R.id.editNotes)
        btnSaveBookmark = view.findViewById(R.id.btnSaveBookmark)
        btnCancel = view.findViewById(R.id.btnCancel)

        txtSourceApp.text = getString(R.string.bookmark_shared_from, sourceAppName)
        loadSourceAppIcon()

        val classification = classifyShare()

        // Set default title (never show a raw URL or preview favicon filename as title)
        var defaultTitle = if (classification.kind == BookmarkShareKind.WEB_LINK) {
            initialTitle.orEmpty()
        } else {
            initialTitle ?: sharedText ?: sharedUris.firstOrNull()?.lastPathSegment ?: ""
        }
        if (defaultTitle.isBlank() || defaultTitle.startsWith("http://", ignoreCase = true) || defaultTitle.startsWith("https://", ignoreCase = true)) {
            val domain = extractDomain(classification.url ?: sharedUrl ?: defaultTitle)
            val siteName = domain.substringBeforeLast('.').substringAfterLast('.').replaceFirstChar { it.uppercase() }
            defaultTitle = if (siteName.isNotBlank()) siteName else sourceAppName
        }
        editTitle.setText(defaultTitle)

        // Asynchronously fetch the real title (video name, band, article) to populate the field
        val url = if (classification.kind == BookmarkShareKind.WEB_LINK) classification.url else null
        if (!url.isNullOrBlank()) {
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                val realTitle = if (BookmarkMetadataScraper.isYouTube(url)) {
                    BookmarkMetadataScraper.fetchYouTubeOEmbed(url)?.first
                } else {
                    BookmarkMetadataScraper.scrape(requireContext(), url).title
                }
                if (!realTitle.isNullOrBlank()) {
                    withContext(Dispatchers.Main) {
                        editTitle.setText(realTitle)
                    }
                }
            }
        }

        btnCancel.setOnClickListener {
            dismiss()
            onFinishedListener?.invoke()
        }

        btnSaveBookmark.setOnClickListener {
            performSave()
        }

        loadGroupsAndAutoSelect()
    }

    private fun classifyShare(): ShareClassification {
        return BookmarkShareClassifier.classify(
            action = shareAction,
            mimeType = shareMimeType,
            extractedUrl = sharedUrl,
            plainText = sharedText,
            uriCount = sharedUris.size
        )
    }

    private fun extractDomain(urlStr: String?): String {
        if (urlStr.isNullOrBlank()) return ""
        return try {
            java.net.URI(urlStr).host?.removePrefix("www.") ?: urlStr
        } catch (_: Exception) {
            urlStr
        }
    }

    private fun loadSourceAppIcon() {
        val pkg = sourcePackage ?: return
        try {
            val pm = requireContext().packageManager
            val icon = pm.getApplicationIcon(pkg)
            imgSourceApp.setImageDrawable(icon)
        } catch (_: Exception) {
            imgSourceApp.setImageResource(R.drawable.ic_bookmark_hub)
        }
    }

    private fun loadGroupsAndAutoSelect() {
        val repo = BookmarkRepository.getInstance(requireContext())
        val classification = classifyShare()
        val groupUrl = if (classification.kind == BookmarkShareKind.WEB_LINK) classification.url else null
        viewLifecycleOwner.lifecycleScope.launch {
            val autoGroup = repo.resolveOrCreateGroup(groupUrl, sourcePackage, sourceAppName)
            val allGroups = repo.getAllGroupsSync()
            availableGroups = allGroups

            val groupNames = allGroups.map { it.name }.toMutableList()
            groupNames.add(getString(R.string.bookmark_new_group))

            val adapter = ArrayAdapter(requireContext(), R.layout.item_dropdown_popup, groupNames)
            adapter.setDropDownViewResource(R.layout.item_dropdown_popup)
            spinnerGroup.adapter = adapter

            val initialIndex = allGroups.indexOfFirst { it.id == autoGroup.id }.coerceAtLeast(0)
            spinnerGroup.setSelection(initialIndex)
            selectedGroup = allGroups.getOrNull(initialIndex)

            spinnerGroup.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (position < allGroups.size) {
                        selectedGroup = allGroups[position]
                    } else {
                        // "+ Create New Group" tapped
                        showCreateNewGroupDialog()
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
    }

    private fun showCreateNewGroupDialog() {
        val ctx = context ?: return
        val dialogView = LayoutInflater.from(ctx).inflate((if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(ctx)) R.layout.dialog_bookmark_create_group_tv else R.layout.dialog_bookmark_create_group), null)
        val edtGroupName = dialogView.findViewById<TextInputEditText>(R.id.edtGroupName)
        val btnCreate = dialogView.findViewById<MaterialButton>(R.id.btnCreate)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancel)

        val dialog = MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnCreate.setOnClickListener {
            val name = edtGroupName.text?.toString()?.trim().orEmpty()
            if (name.isNotEmpty()) {
                viewLifecycleOwner.lifecycleScope.launch {
                    val newGroup = BookmarkGroupEntity(
                        id = "group_${UUID.randomUUID()}",
                        name = name,
                        iconResName = "ic_folder",
                        colorHex = "#3B82F6",
                        isAutoGroup = false,
                        sortOrder = 50
                    )
                    BookmarkRepository.getInstance(ctx).insertGroup(newGroup)
                    loadGroupsAndAutoSelect()
                    dialog.dismiss()
                }
            }
        }

        btnCancel.setOnClickListener {
            spinnerGroup.setSelection(0)
            dialog.dismiss()
        }

        dialog.setOnCancelListener {
            spinnerGroup.setSelection(0)
        }

        dialog.show()
    }

    private fun performSave() {
        val context = context ?: return
        val group = selectedGroup ?: return
        val title = editTitle.text?.toString()?.trim().orEmpty().ifBlank {
            sharedUrl ?: sharedText ?: "Bookmark"
        }
        val notes = editNotes.text?.toString()?.trim()?.takeIf { it.isNotBlank() }

        btnSaveBookmark.isEnabled = false

        viewLifecycleOwner.lifecycleScope.launch {
            val repo = BookmarkRepository.getInstance(context)
            val classification = classifyShare()

            when (classification.kind) {
                BookmarkShareKind.WEB_LINK -> {
                    val url = classification.url ?: sharedUrl
                    if (!url.isNullOrBlank()) {
                        var fallbackPreviewPath: String? = null
                        var handedOffToEnrich = false
                        try {
                            fallbackPreviewPath = if (classification.hasFallbackPreviewUri && sharedUris.isNotEmpty()) {
                                BookmarkFileCloner.clonePreviewThumbnail(context, sharedUris.first())
                            } else {
                                null
                            }
                            val item = BookmarkEntity(
                                id = UUID.randomUUID().toString(),
                                title = title,
                                url = url,
                                contentType = BookmarkContentType.LINK,
                                sourcePackage = sourcePackage.orEmpty(),
                                sourceAppName = sourceAppName,
                                groupId = group.id,
                                groupName = group.name,
                                notes = notes
                            )
                            val (saved, _) = repo.saveBookmark(item)
                            repo.enrichBookmarkAsync(saved, fallbackPreviewPath)
                            handedOffToEnrich = true
                            Toast.makeText(context, getString(R.string.bookmark_saved_success, group.name), Toast.LENGTH_SHORT).show()
                        } finally {
                            if (!handedOffToEnrich && !fallbackPreviewPath.isNullOrBlank()) {
                                runCatching { File(fallbackPreviewPath).delete() }
                            }
                        }
                    }
                    dismiss()
                    onFinishedListener?.invoke()
                }

                BookmarkShareKind.MEDIA_FILES -> {
                    for (uri in sharedUris) {
                        val cloned = BookmarkFileCloner.cloneStream(context, uri)
                        if (cloned != null) {
                            val item = BookmarkEntity(
                                id = UUID.randomUUID().toString(),
                                title = if (sharedUris.size == 1) title else cloned.fileName,
                                filePath = cloned.filePath,
                                thumbnailPath = cloned.thumbnailPath,
                                contentType = cloned.contentType,
                                sourcePackage = sourcePackage.orEmpty(),
                                sourceAppName = sourceAppName,
                                groupId = group.id,
                                groupName = group.name,
                                notes = notes,
                                fileSizeBytes = cloned.fileSize
                            )
                            repo.saveBookmark(item)
                        }
                    }
                    Toast.makeText(context, getString(R.string.bookmark_saved_success, group.name), Toast.LENGTH_SHORT).show()
                    dismiss()
                    onFinishedListener?.invoke()
                }

                BookmarkShareKind.TEXT_NOTE -> {
                    val text = sharedText
                    if (!text.isNullOrBlank()) {
                        val item = BookmarkEntity(
                            id = UUID.randomUUID().toString(),
                            title = title,
                            notes = text,
                            contentType = BookmarkContentType.TEXT_NOTE,
                            sourcePackage = sourcePackage.orEmpty(),
                            sourceAppName = sourceAppName,
                            groupId = group.id,
                            groupName = group.name
                        )
                        repo.saveBookmark(item)
                        Toast.makeText(context, getString(R.string.bookmark_saved_success, group.name), Toast.LENGTH_SHORT).show()
                    }
                    dismiss()
                    onFinishedListener?.invoke()
                }

                BookmarkShareKind.EMPTY -> {
                    dismiss()
                    onFinishedListener?.invoke()
                }
            }
        }
    }

    companion object {
        fun newInstance(
            sourcePackage: String?,
            sourceAppName: String,
            sharedUrl: String?,
            sharedText: String?,
            sharedUris: List<Uri>,
            initialTitle: String? = null,
            shareAction: String? = null,
            shareMimeType: String? = null,
            onFinished: () -> Unit
        ): BookmarkQuickSaveBottomSheet {
            return BookmarkQuickSaveBottomSheet().apply {
                this.sourcePackage = sourcePackage
                this.sourceAppName = sourceAppName
                this.sharedUrl = sharedUrl
                this.sharedText = sharedText
                this.sharedUris = sharedUris
                this.initialTitle = initialTitle
                this.shareAction = shareAction
                this.shareMimeType = shareMimeType
                this.onFinishedListener = onFinished
            }
        }
    }
}
