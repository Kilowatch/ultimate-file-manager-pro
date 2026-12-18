package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.switchmaterial.SwitchMaterial
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Shared settings screen (Mobile & Android TV) for granular list item metadata visibility.
 * Shows a live Folder + File preview card at the top that updates immediately as any of
 * the five toggles changes.
 */
class ListMetadataSettingsActivity : AppCompatActivity() {

    private var isTv = false

    private lateinit var txtPreviewFolderInfo: TextView
    private lateinit var txtPreviewFileInfo: TextView
    private lateinit var txtPreviewFileSize: TextView

    private lateinit var switchFolderItemCount: SwitchMaterial
    private lateinit var txtFolderItemCountSubtitle: TextView
    private lateinit var switchFolderSize: SwitchMaterial
    private lateinit var txtFolderSizeSubtitle: TextView
    private lateinit var switchFolderDate: SwitchMaterial
    private lateinit var txtFolderDateSubtitle: TextView
    private lateinit var switchFileSize: SwitchMaterial
    private lateinit var txtFileSizeSubtitle: TextView
    private lateinit var switchFileDate: SwitchMaterial
    private lateinit var txtFileDateSubtitle: TextView

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        isTv = DeviceUtils.isTvDevice(this)
        setContentView(
            if (isTv) R.layout.activity_list_metadata_settings_tv
            else R.layout.activity_list_metadata_settings
        )

        val root = findViewById<View>(R.id.main)
        val toolbar = findViewById<View>(if (isTv) R.id.layoutToolbar else R.id.toolbar)
        val scrollView = findViewById<View>(R.id.scrollView)
        val baseScrollBottom = scrollView.paddingBottom
        val baseToolbarTop = toolbar.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            toolbar.setPadding(
                toolbar.paddingLeft,
                baseToolbarTop + bars.top,
                toolbar.paddingRight,
                toolbar.paddingBottom
            )
            scrollView.setPadding(
                scrollView.paddingLeft,
                scrollView.paddingTop,
                scrollView.paddingRight,
                baseScrollBottom + bars.bottom
            )
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }

        txtPreviewFolderInfo = findViewById(R.id.txtPreviewFolderInfo)
        txtPreviewFileInfo = findViewById(R.id.txtPreviewFileInfo)
        txtPreviewFileSize = findViewById(R.id.txtPreviewFileSize)

        switchFolderItemCount = findViewById(R.id.switchFolderItemCount)
        txtFolderItemCountSubtitle = findViewById(R.id.txtFolderItemCountSubtitle)
        switchFolderSize = findViewById(R.id.switchFolderSize)
        txtFolderSizeSubtitle = findViewById(R.id.txtFolderSizeSubtitle)
        switchFolderDate = findViewById(R.id.switchFolderDate)
        txtFolderDateSubtitle = findViewById(R.id.txtFolderDateSubtitle)
        switchFileSize = findViewById(R.id.switchFileSize)
        txtFileSizeSubtitle = findViewById(R.id.txtFileSizeSubtitle)
        switchFileDate = findViewById(R.id.switchFileDate)
        txtFileDateSubtitle = findViewById(R.id.txtFileDateSubtitle)

        val firstCard = findViewById<View>(R.id.cardFolderItemCount)
        wireToggleRow(
            cardId = R.id.cardFolderItemCount,
            sw = switchFolderItemCount,
            get = { ListMetadataPreferenceManager.isFolderItemCountVisible(this) },
            set = { ListMetadataPreferenceManager.setFolderItemCountVisible(this, it) }
        )
        wireToggleRow(
            cardId = R.id.cardFolderSize,
            sw = switchFolderSize,
            get = { ListMetadataPreferenceManager.isFolderSizeVisible(this) },
            set = { ListMetadataPreferenceManager.setFolderSizeVisible(this, it) }
        )
        wireToggleRow(
            cardId = R.id.cardFolderDate,
            sw = switchFolderDate,
            get = { ListMetadataPreferenceManager.isFolderLastModifiedVisible(this) },
            set = { ListMetadataPreferenceManager.setFolderLastModifiedVisible(this, it) }
        )
        wireToggleRow(
            cardId = R.id.cardFileSize,
            sw = switchFileSize,
            get = { ListMetadataPreferenceManager.isFileSizeVisible(this) },
            set = { ListMetadataPreferenceManager.setFileSizeVisible(this, it) }
        )
        wireToggleRow(
            cardId = R.id.cardFileDate,
            sw = switchFileDate,
            get = { ListMetadataPreferenceManager.isFileLastModifiedVisible(this) },
            set = { ListMetadataPreferenceManager.setFileLastModifiedVisible(this, it) }
        )

        refreshUi()

        if (isTv) {
            firstCard.requestFocus()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun wireToggleRow(
        cardId: Int,
        sw: SwitchMaterial,
        get: () -> Boolean,
        set: (Boolean) -> Unit
    ) {
        val card = findViewById<View>(cardId)
        card.setOnClickListener {
            val next = !get()
            set(next)
            card.isSelected = isTv && next
            sw.isChecked = next
            refreshUi()
        }
    }

    private fun updateToggleState(
        cardId: Int,
        sw: SwitchMaterial,
        subtitleView: TextView,
        enabled: Boolean,
        onRes: Int,
        offRes: Int
    ) {
        val card = findViewById<View>(cardId)
        sw.isChecked = enabled
        val subtitle = getString(if (enabled) onRes else offRes)
        subtitleView.text = subtitle
        card.isSelected = isTv && enabled
        ViewCompat.setStateDescription(card, subtitle)
    }

    private fun refreshUi() {
        val showFolderItems = ListMetadataPreferenceManager.isFolderItemCountVisible(this)
        val showFolderSize = ListMetadataPreferenceManager.isFolderSizeVisible(this)
        val showFolderDate = ListMetadataPreferenceManager.isFolderLastModifiedVisible(this)
        val showFileSize = ListMetadataPreferenceManager.isFileSizeVisible(this)
        val showFileDate = ListMetadataPreferenceManager.isFileLastModifiedVisible(this)

        updateToggleState(
            cardId = R.id.cardFolderItemCount,
            sw = switchFolderItemCount,
            subtitleView = txtFolderItemCountSubtitle,
            enabled = showFolderItems,
            onRes = R.string.list_metadata_folder_item_count_on,
            offRes = R.string.list_metadata_folder_item_count_off
        )
        updateToggleState(
            cardId = R.id.cardFolderSize,
            sw = switchFolderSize,
            subtitleView = txtFolderSizeSubtitle,
            enabled = showFolderSize,
            onRes = R.string.list_metadata_folder_size_on,
            offRes = R.string.list_metadata_folder_size_off
        )
        updateToggleState(
            cardId = R.id.cardFolderDate,
            sw = switchFolderDate,
            subtitleView = txtFolderDateSubtitle,
            enabled = showFolderDate,
            onRes = R.string.list_metadata_folder_date_on,
            offRes = R.string.list_metadata_folder_date_off
        )
        updateToggleState(
            cardId = R.id.cardFileSize,
            sw = switchFileSize,
            subtitleView = txtFileSizeSubtitle,
            enabled = showFileSize,
            onRes = R.string.list_metadata_file_size_on,
            offRes = R.string.list_metadata_file_size_off
        )
        updateToggleState(
            cardId = R.id.cardFileDate,
            sw = switchFileDate,
            subtitleView = txtFileDateSubtitle,
            enabled = showFileDate,
            onRes = R.string.list_metadata_file_date_on,
            offRes = R.string.list_metadata_file_date_off
        )

        // Live preview: Folder
        val folderInfo = ListMetadataFormatter.formatFolderSubtitle(
            itemCountText = getString(R.string.list_metadata_preview_folder_items),
            showItemCount = showFolderItems,
            sizeText = getString(R.string.list_metadata_preview_folder_size),
            showSize = showFolderSize,
            dateText = getString(R.string.list_metadata_preview_folder_date),
            showDate = showFolderDate
        )
        txtPreviewFolderInfo.text = folderInfo
        txtPreviewFolderInfo.visibility = if (folderInfo.isNotEmpty()) View.VISIBLE else View.GONE

        // Live preview: File (matches FileAdapter list layout: date in info, size on right)
        val fileDate = if (showFileDate) getString(R.string.list_metadata_preview_file_date) else ""
        txtPreviewFileInfo.text = fileDate
        txtPreviewFileInfo.visibility = if (fileDate.isNotEmpty()) View.VISIBLE else View.GONE

        if (showFileSize) {
            txtPreviewFileSize.text = getString(R.string.list_metadata_preview_file_size)
            txtPreviewFileSize.visibility = View.VISIBLE
        } else {
            txtPreviewFileSize.visibility = View.GONE
        }
    }
}
