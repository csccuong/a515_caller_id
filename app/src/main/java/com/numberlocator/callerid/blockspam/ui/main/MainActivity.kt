package com.numberlocator.callerid.blockspam.ui.main

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.view.isVisible
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.ads.AdsManager
import com.numberlocator.callerid.blockspam.ads.RemoteConfigs
import com.numberlocator.callerid.blockspam.databinding.ActivityMainBinding
import com.numberlocator.callerid.blockspam.domain.model.DeviceContact
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer
import com.numberlocator.callerid.blockspam.domain.usecase.T9SearchHelper
import com.numberlocator.callerid.blockspam.ui.detail.CallerDetailActivity
import com.numberlocator.callerid.blockspam.ui.idplus.IdPlusActivity
import com.numberlocator.callerid.blockspam.ui.insights.InsightsActivity
import com.numberlocator.callerid.blockspam.ui.onboarding.OnboardingActivity
import com.numberlocator.callerid.blockspam.ui.sms.SmsInboxActivity
import com.numberlocator.callerid.blockspam.util.BackupFileHelper
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.numberlocator.callerid.blockspam.util.CountryRegionHelper
import com.numberlocator.callerid.blockspam.util.LocaleHelper
import com.numberlocator.callerid.blockspam.util.PermissionHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val searchViewModel: MainSearchViewModel by viewModels()

    private var lastDismissedClipboardPhone: String? = null
    private var searchableT9Entries: List<DeviceContact> = emptyList()
    private lateinit var embeddedT9Adapter: T9MatchAdapter
    private var suppressNextTabInter: Boolean = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        BackupFileHelper.exportToUri(this, uri)
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        BackupFileHelper.importFromUri(this, uri) {
            updateDrawerHeader()
            refreshEmbeddedT9Sources()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val repo = CallerIdApplication.get().repository
        val isDialIntent = intent?.action == Intent.ACTION_DIAL || intent?.action == Intent.ACTION_VIEW
        val isShortcutLaunch = !intent?.getStringExtra(EXTRA_SHORTCUT).isNullOrBlank()
        if (!repo.settings.value.onboardingCompleted && !isDialIntent && !isShortcutLaunch) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupBackNavigation()
        setupTopToolbarAndSearch()
        setupTabsAndPager()
        setupBottomActionBar()
        setupDrawerMenu()
        setupEmbeddedDialpad()
        setupClipboardBanner()
        observeReactiveState()

        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        updateProtectionBanner()
        updateDrawerHeader()
        listOf(
            binding.bbIdPlus,
            binding.bbBlockSpam,
            binding.bbInsights,
            binding.bbSms,
            binding.bbSettings
        ).forEach { it.isEnabled = true }
        loadHomeBottomAds()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            checkClipboardForPhoneNumber()
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    binding.drawerLayout.isDrawerOpen(GravityCompat.START) -> {
                        binding.drawerLayout.closeDrawer(GravityCompat.START)
                    }
                    binding.embeddedKeypadContainer.isVisible -> {
                        hideEmbeddedKeypad()
                    }
                    !binding.etQuickLookup.text.isNullOrEmpty() -> {
                        binding.etQuickLookup.setText("")
                    }
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })
    }

    private fun setupTopToolbarAndSearch() {
        binding.btnOpenDrawer.setOnClickListener {
            binding.drawerLayout.openDrawer(GravityCompat.START)
        }

        binding.etQuickLookup.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString().orEmpty()
                binding.btnClearSearch.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
                searchViewModel.setSearchQuery(query)
            }
        })

        binding.btnClearSearch.setOnClickListener {
            binding.etQuickLookup.setText("")
        }

        binding.btnQuickLookup.setOnClickListener {
            performQuickLookup()
        }

        binding.etQuickLookup.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performQuickLookup()
                true
            } else {
                false
            }
        }

        binding.bannerProtectionStatus.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    private fun setupTabsAndPager() {
        binding.vpHomeTabs.offscreenPageLimit = 1
        binding.vpHomeTabs.adapter = object : FragmentStateAdapter(this) {
            override fun getItemCount(): Int = 2
            override fun createFragment(position: Int): Fragment {
                return if (position == 0) CallsFragment() else ContactsFragment()
            }
        }

        binding.homeTabs.tabIconTint = binding.homeTabs.tabTextColors

        TabLayoutMediator(binding.homeTabs, binding.vpHomeTabs, true, false) { tab, position ->
            if (position == 0) {
                tab.text = getString(R.string.nav_calls)
                tab.icon = ContextCompat.getDrawable(this, R.drawable.ic_call_log_24)
            } else {
                tab.text = getString(R.string.nav_contacts)
                tab.icon = ContextCompat.getDrawable(this, R.drawable.ic_contacts)
            }
        }.attach()

        binding.homeTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                if (suppressNextTabInter) {
                    suppressNextTabInter = false
                    return
                }
                AdsManager.showInterHome(this@MainActivity) {}
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
    }

    private fun setupBottomActionBar() {
        binding.bbIdPlus.setOnClickListener { view ->
            openTabWithInter(view) { launchSingleTop(IdPlusActivity::class.java) }
        }
        binding.bbBlockSpam.setOnClickListener { view ->
            openTabWithInter(view) { launchSingleTop(BlockSpamActivity::class.java) }
        }
        binding.bbInsights.setOnClickListener { view ->
            openTabWithInter(view) { launchSingleTop(InsightsActivity::class.java) }
        }
        binding.bbSms.setOnClickListener { view ->
            openTabWithInter(view) { launchSingleTop(SmsInboxActivity::class.java) }
        }
        binding.bbSettings.setOnClickListener {
            launchSingleTop(SettingsActivity::class.java)
        }
    }

    private fun openTabWithInter(navButton: View?, action: () -> Unit) {
        navButton?.isEnabled = false
        AdsManager.showInterTab(this) {
            action()
            navButton?.isEnabled = true
        }
    }

    fun runWithInterHome(action: () -> Unit) {
        AdsManager.showInterHome(this, action)
    }

    private fun loadHomeBottomAds() {
        if (isFinishing || isDestroyed) return
        if (binding.embeddedKeypadContainer.isVisible || !RemoteConfigs.native_home || !AdsManager.isFullAdsEnabled()) {
            binding.frAdsBanner.visibility = View.GONE
            return
        }

        AdsManager.showNativeHome(
            activity = this,
            container = binding.frAdsBanner,
            onLoaded = {
                if (!isFinishing && !isDestroyed && !binding.embeddedKeypadContainer.isVisible) {
                    binding.frAdsBanner.visibility = View.VISIBLE
                }
            },
            onFailed = {
                if (!isFinishing && !isDestroyed) {
                    binding.frAdsBanner.visibility = View.GONE
                }
            }
        )
    }

    private fun launchSingleTop(target: Class<*>) {
        startActivity(Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun setupDrawerMenu() {
        binding.drawerLayout.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) {
                updateDrawerHeader()
            }
        })

        binding.drawerBtnRegion.setOnClickListener {
            CountryPickerBottomSheet().show(supportFragmentManager, "country_picker_sheet")
        }
        binding.drawerBtnSettingsQuick.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.drawerItemIdPlus.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            openTabWithInter(null) { startActivity(Intent(this, IdPlusActivity::class.java)) }
        }
        binding.drawerItemSms.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            openTabWithInter(null) { startActivity(Intent(this, SmsInboxActivity::class.java)) }
        }
        binding.drawerItemBlockSpam.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            openTabWithInter(null) { startActivity(Intent(this, BlockSpamActivity::class.java)) }
        }
        binding.drawerItemInsights.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            openTabWithInter(null) { startActivity(Intent(this, InsightsActivity::class.java)) }
        }
        binding.drawerItemBackup.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            showBackupChooserDialog()
        }
        binding.drawerItemBirthdays.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            hideEmbeddedKeypad()
            if (binding.vpHomeTabs.currentItem != 1) suppressNextTabInter = true
            binding.vpHomeTabs.setCurrentItem(1, true)
            searchViewModel.triggerContactsBirthdaysFilter()
        }
        binding.drawerItemReminders.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            hideEmbeddedKeypad()
            if (binding.vpHomeTabs.currentItem != 0) suppressNextTabInter = true
            binding.vpHomeTabs.setCurrentItem(0, true)
            searchViewModel.triggerCallsReminderFilter()
        }
        binding.drawerItemSpeedDial.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            startActivity(Intent(this, SpeedDialActivity::class.java))
        }
        binding.drawerItemSettings.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.drawerItemTheme.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            MainDialogsHelper.showThemePickerDialog(this)
        }
        binding.drawerItemOnboarding.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            startActivity(Intent(this, OnboardingActivity::class.java))
        }
    }

    private fun showBackupChooserDialog() {
        val options = arrayOf(
            getString(R.string.main_backup_export),
            getString(R.string.main_backup_import)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.main_backup_title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> exportBackupLauncher.launch(BackupFileHelper.suggestedFilename())
                    1 -> importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                }
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun setupEmbeddedDialpad() {
        binding.etEmbeddedDial.showSoftInputOnFocus = false

        embeddedT9Adapter = T9MatchAdapter(
            onRowClick = { entry ->
                showLookupDialog(entry.phoneNumber)
            },
            onDialClick = { entry ->
                CallActionHelper.placeCall(this, entry.phoneNumber)
            }
        )
        binding.rvHomeT9Matches.layoutManager = LinearLayoutManager(this)
        binding.rvHomeT9Matches.adapter = embeddedT9Adapter

        binding.fabDialPad.setOnClickListener {
            showEmbeddedKeypad()
        }
        binding.btnEmbeddedHide.setOnClickListener {
            hideEmbeddedKeypad()
        }

        val digitKeys = listOf(
            binding.embKey1 to "1",
            binding.embKey2 to "2",
            binding.embKey3 to "3",
            binding.embKey4 to "4",
            binding.embKey5 to "5",
            binding.embKey6 to "6",
            binding.embKey7 to "7",
            binding.embKey8 to "8",
            binding.embKey9 to "9",
            binding.embKeyStar to "*",
            binding.embKey0 to "0",
            binding.embKeyHash to "#"
        )
        digitKeys.forEach { (keyView, token) ->
            keyView.setOnClickListener {
                val s = CallerIdApplication.get().repository.settings.value
                CallActionHelper.playKeyFeedback(this, token[0], s.dialPadTones, s.dialPadVibrate)
                appendDialToken(token)
            }
        }

        binding.embKey0.setOnLongClickListener {
            val s = CallerIdApplication.get().repository.settings.value
            CallActionHelper.playKeyFeedback(this, '0', false, s.dialPadVibrate)
            appendDialToken("+")
            true
        }

        val speedDialKeys = listOf(
            binding.embKey2 to 2,
            binding.embKey3 to 3,
            binding.embKey4 to 4,
            binding.embKey5 to 5,
            binding.embKey6 to 6,
            binding.embKey7 to 7,
            binding.embKey8 to 8,
            binding.embKey9 to 9
        )
        speedDialKeys.forEach { (keyView, digit) ->
            keyView.setOnLongClickListener {
                handleEmbeddedSpeedDialLongPress(digit)
                true
            }
        }

        binding.btnEmbeddedBackspace.setOnClickListener {
            val current = binding.etEmbeddedDial.text?.toString().orEmpty()
            if (current.isNotEmpty()) {
                val updated = current.dropLast(1)
                binding.etEmbeddedDial.setText(updated)
                binding.etEmbeddedDial.setSelection(updated.length)
                updateEmbeddedT9Match()
            }
        }
        binding.btnEmbeddedBackspace.setOnLongClickListener {
            binding.etEmbeddedDial.setText("")
            updateEmbeddedT9Match()
            true
        }

        binding.btnEmbeddedLookup.setOnClickListener {
            val number = binding.etEmbeddedDial.text?.toString()?.trim().orEmpty()
            if (number.isBlank()) {
                Toast.makeText(this, R.string.main_enter_lookup_number, Toast.LENGTH_SHORT).show()
            } else {
                showLookupDialog(number)
            }
        }

        binding.btnEmbeddedCall.setOnClickListener {
            val typed = binding.etEmbeddedDial.text?.toString()?.trim().orEmpty()
            if (typed.isBlank()) {
                val recentNumber = CallerIdApplication.get().repository.callHistory.value
                    .firstOrNull { !PhoneNormalizer.isPrivateOrHidden(it.rawNumber) }
                    ?.rawNumber.orEmpty()
                if (recentNumber.isNotBlank()) {
                    binding.etEmbeddedDial.setText(recentNumber)
                    binding.etEmbeddedDial.setSelection(recentNumber.length)
                    updateEmbeddedT9Match()
                } else {
                    Toast.makeText(this, R.string.main_enter_phone_number, Toast.LENGTH_SHORT).show()
                }
            } else {
                CallActionHelper.placeCall(this, typed)
            }
        }
    }

    private fun handleEmbeddedSpeedDialLongPress(digit: Int) {
        val repo = CallerIdApplication.get().repository
        val s = repo.settings.value
        CallActionHelper.playKeyFeedback(this, '0' + digit, false, s.dialPadVibrate)

        val currentInput = binding.etEmbeddedDial.text?.toString()?.trim().orEmpty()
        if (currentInput.isNotEmpty()) {
            MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.main_speed_dial_assign_title, digit))
                .setMessage(getString(R.string.main_speed_dial_assign_msg, currentInput, digit))
                .setPositiveButton(getString(R.string.main_speed_dial_assign_btn, digit)) { _, _ ->
                    val resolvedName = repo.lookupCaller(currentInput).displayName
                    repo.assignSpeedDial(digit, currentInput, resolvedName)
                    Toast.makeText(this, getString(R.string.main_speed_dial_assigned_toast, digit, resolvedName), Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
            return
        }

        val entry = repo.getSpeedDial(digit)
        if (entry != null) {
            Toast.makeText(this, getString(R.string.main_speed_dial_calling_toast, digit, entry.displayName), Toast.LENGTH_SHORT).show()
            CallActionHelper.placeCall(this, entry.rawNumber)
        } else {
            startActivity(Intent(this, SpeedDialActivity::class.java))
        }
    }

    private fun showEmbeddedKeypad(prefill: String? = null) {
        currentFocus?.let { view ->
            getSystemService(InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(view.windowToken, 0)
        }
        binding.frAdsBanner.visibility = View.GONE
        refreshEmbeddedT9Sources()
        binding.embeddedKeypadContainer.visibility = View.VISIBLE
        binding.fabDialPad.hide()
        if (prefill != null) {
            binding.etEmbeddedDial.setText(prefill)
            binding.etEmbeddedDial.setSelection(prefill.length)
        }
        updateEmbeddedT9Match()
    }

    private fun hideEmbeddedKeypad() {
        binding.embeddedKeypadContainer.visibility = View.GONE
        binding.rvHomeT9Matches.visibility = View.GONE
        binding.fabDialPad.show()
        loadHomeBottomAds()
    }

    private fun appendDialToken(token: String) {
        val updated = binding.etEmbeddedDial.text?.toString().orEmpty() + token
        binding.etEmbeddedDial.setText(updated)
        binding.etEmbeddedDial.setSelection(updated.length)
        updateEmbeddedT9Match()
    }

    private fun refreshEmbeddedT9Sources() {
        val app = CallerIdApplication.get()
        lifecycleScope.launch {
            val entries = withContext(Dispatchers.IO) {
                val settings = app.repository.settings.value
                val contacts = app.contactsDataSource.loadAllContacts(
                    defaultCountryCode = settings.defaultCountryCode,
                    defaultRegionCode = settings.defaultRegionCode
                )
                T9SearchHelper.buildSearchableEntries(
                    contacts = contacts,
                    history = app.repository.callHistory.value,
                    defaultCountryCode = settings.defaultCountryCode,
                    defaultRegionCode = settings.defaultRegionCode
                )
            }
            searchableT9Entries = entries
            if (binding.embeddedKeypadContainer.isVisible) {
                updateEmbeddedT9Match()
            }
        }
    }

    private fun updateEmbeddedT9Match() {
        if (!binding.embeddedKeypadContainer.isVisible) {
            binding.rvHomeT9Matches.visibility = View.GONE
            return
        }
        val rawQuery = binding.etEmbeddedDial.text?.toString()?.trim().orEmpty()
        val matches = T9SearchHelper.filterMatches(searchableT9Entries, rawQuery, limit = 8)
        embeddedT9Adapter.submit(matches)
        binding.rvHomeT9Matches.visibility = if (matches.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun observeReactiveState() {
        val repo = CallerIdApplication.get().repository
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(
                        repo.blockedNumbers,
                        repo.blockedRules,
                        repo.spamEntries
                    ) { numbers, rules, spam ->
                        numbers.size + rules.size + spam.size
                    }.collect { total ->
                        if (total > 0) {
                            binding.tvBottomSpamBadge.text = if (total > 99) "99+" else total.toString()
                            binding.tvBottomSpamBadge.visibility = View.VISIBLE
                        } else {
                            binding.tvBottomSpamBadge.visibility = View.GONE
                        }
                    }
                }
                launch {
                    repo.settings.collect {
                        updateDrawerHeader()
                    }
                }
            }
        }
    }

    private fun setupClipboardBanner() {
        binding.btnClipboardDismiss.setOnClickListener {
            lastDismissedClipboardPhone = binding.btnClipboardLookup.tag as? String
            binding.cardClipboardBanner.visibility = View.GONE
        }
        binding.btnClipboardLookup.setOnClickListener {
            val number = (it.tag as? String).orEmpty()
            if (number.isNotBlank()) {
                lastDismissedClipboardPhone = number
                binding.cardClipboardBanner.visibility = View.GONE
                showLookupDialog(number)
            }
        }
        binding.btnClipboardCall.setOnClickListener {
            val number = (binding.btnClipboardLookup.tag as? String).orEmpty()
            if (number.isNotBlank()) {
                lastDismissedClipboardPhone = number
                binding.cardClipboardBanner.visibility = View.GONE
                CallActionHelper.placeCall(this, number)
            }
        }
    }

    private fun checkClipboardForPhoneNumber() {
        val repo = CallerIdApplication.get().repository
        if (!repo.settings.value.clipboardLookupEnabled) {
            binding.cardClipboardBanner.visibility = View.GONE
            return
        }
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        val clip = runCatching {
            if (cm.hasPrimaryClip()) cm.primaryClip else null
        }.getOrNull() ?: return
        if (clip.itemCount <= 0) return

        val rawText = runCatching { clip.getItemAt(0)?.coerceToText(this)?.toString() }.getOrNull()
        val extracted = PhoneNormalizer.extractClipboardPhone(rawText) ?: return
        if (extracted == lastDismissedClipboardPhone) return

        binding.btnClipboardLookup.tag = extracted
        binding.tvClipboardNumber.text = getString(R.string.main_clipboard_copied, extracted)
        binding.cardClipboardBanner.visibility = View.VISIBLE
    }

    private fun performQuickLookup() {
        val query = binding.etQuickLookup.text?.toString()?.trim().orEmpty()
        if (query.isEmpty()) {
            Toast.makeText(this, R.string.main_enter_search_query, Toast.LENGTH_SHORT).show()
            return
        }

        val digitCount = query.count { it.isDigit() }
        val hasLetters = query.any { it.isLetter() }
        if (!hasLetters && (digitCount >= 3 || query.startsWith("+"))) {
            showLookupDialog(query)
            return
        }

        val app = CallerIdApplication.get()
        val s = app.repository.settings.value
        val qLower = query.lowercase()
        val matches = LinkedHashMap<String, String>()

        app.contactsDataSource.loadAllContacts(s.defaultCountryCode, s.defaultRegionCode)
            .filter {
                it.name.lowercase().contains(qLower) ||
                    it.phoneNumber.contains(query) ||
                    it.normalizedNumber.contains(query)
            }
            .take(10)
            .forEach { c ->
                val key = c.normalizedNumber.ifBlank { c.phoneNumber }
                matches.putIfAbsent(key, "${c.name} • ${c.phoneNumber}")
            }

        app.repository.offlineDirectory
            .filter {
                it.name.lowercase().contains(qLower) ||
                    it.category.lowercase().contains(qLower) ||
                    it.number.contains(query)
            }
            .take(8)
            .forEach { d ->
                matches.putIfAbsent(d.number, "${d.name} (${d.category}) • ${d.number}")
            }

        app.repository.callHistory.value
            .filter {
                it.displayName.lowercase().contains(qLower) ||
                    it.rawNumber.contains(query) ||
                    it.note.lowercase().contains(qLower)
            }
            .take(8)
            .forEach { h ->
                if (h.rawNumber.isNotBlank()) {
                    val key = PhoneNormalizer.normalize(h.rawNumber, s.defaultCountryCode, s.defaultRegionCode)
                        .ifBlank { h.rawNumber }
                    matches.putIfAbsent(key, "${h.displayName} • ${h.rawNumber}")
                }
            }

        when {
            matches.isEmpty() -> {
                Toast.makeText(this, getString(R.string.main_search_no_results, query), Toast.LENGTH_SHORT).show()
            }
            matches.size == 1 -> {
                showLookupDialog(matches.keys.first())
            }
            else -> {
                val numbers = matches.keys.toList()
                val labels = matches.values.toTypedArray()
                MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.main_search_results_title, query))
                    .setItems(labels) { _, which ->
                        showLookupDialog(numbers[which])
                    }
                    .setNegativeButton(R.string.action_close, null)
                    .show()
            }
        }
    }

    fun showLookupDialog(rawNumber: String) {
        AdsManager.showInterHome(this) {
            startActivity(CallerDetailActivity.createIntent(this, rawNumber))
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val shortcutTarget = intent?.getStringExtra(EXTRA_SHORTCUT)
        if (!shortcutTarget.isNullOrBlank()) {
            intent.removeExtra(EXTRA_SHORTCUT)
            handleShortcutLaunch(shortcutTarget)
            return
        }

        val detailNum = intent?.getStringExtra(EXTRA_OPEN_CALLER_DETAIL)
        if (!detailNum.isNullOrBlank()) {
            intent.removeExtra(EXTRA_OPEN_CALLER_DETAIL)
            showLookupDialog(detailNum)
            return
        }

        val data = intent?.data
        if (intent?.action == Intent.ACTION_DIAL) {
            val number = if (data?.scheme == "tel") data.schemeSpecificPart.orEmpty() else ""
            showEmbeddedKeypad(prefill = number)
            return
        }

        if (data?.scheme == "tel") {
            val number = data.schemeSpecificPart.orEmpty()
            if (number.isNotBlank()) {
                binding.etQuickLookup.setText(number)
                showLookupDialog(number)
            }
        }
    }

    private fun handleShortcutLaunch(shortcutTarget: String) {
        CallerIdApplication.get().suppressAoaTemporarilyForShortcut()
        if (binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
        }
        when (shortcutTarget) {
            SHORTCUT_OPEN_DIALPAD -> {
                showEmbeddedKeypad()
            }
            SHORTCUT_VIEW_CONTACTS -> {
                binding.embeddedKeypadContainer.visibility = View.GONE
                binding.rvHomeT9Matches.visibility = View.GONE
                binding.fabDialPad.show()
                if (binding.vpHomeTabs.currentItem != 1) {
                    suppressNextTabInter = true
                }
                binding.vpHomeTabs.setCurrentItem(1, false)
            }
            SHORTCUT_VIEW_MESSAGES -> {
                launchSingleTop(SmsInboxActivity::class.java)
            }
            SHORTCUT_BLOCK_SETTING -> {
                startActivity(
                    BlockSpamActivity.createIntent(this, openBlockSettings = true)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }
    }

    private fun updateProtectionBanner() {
        val screeningOn = PermissionHelper.isCallScreeningRoleHeld(this)
        val overlayOn = PermissionHelper.hasOverlayPermission(this)
        val runtimeOn = PermissionHelper.hasAllRuntimePermissions(this)

        if (screeningOn && overlayOn && runtimeOn) {
            binding.bannerProtectionStatus.visibility = View.GONE
        } else {
            binding.bannerProtectionStatus.visibility = View.VISIBLE
            binding.tvProtectionStatus.text = getString(
                when {
                    !runtimeOn -> R.string.main_protection_runtime
                    !screeningOn && !overlayOn -> R.string.main_protection_both
                    !screeningOn -> R.string.main_protection_screening
                    else -> R.string.main_protection_overlay
                }
            )
        }
    }

    private fun updateDrawerHeader() {
        val s = CallerIdApplication.get().repository.settings.value
        val activeCountry = when {
            s.defaultRegionCode.isNotBlank() -> CountryRegionHelper.optionForRegion(s.defaultRegionCode)
            s.defaultCountryCode.isNotBlank() -> CountryRegionHelper.optionForCallingCode(s.defaultCountryCode)
            else -> CountryRegionHelper.detectDeviceRegion(this)
        }
        binding.drawerBtnRegion.text = "${activeCountry.regionCode} +${activeCountry.callingCode}"

        val screeningOn = PermissionHelper.isCallScreeningRoleHeld(this)
        val overlayOn = PermissionHelper.hasOverlayPermission(this)
        binding.drawerSubtitleStatus.text = getString(
            when {
                screeningOn && overlayOn -> R.string.drawer_status_full
                screeningOn -> R.string.drawer_status_no_overlay
                overlayOn -> R.string.drawer_status_no_screening
                else -> R.string.drawer_status_none
            }
        )
    }

    companion object {
        const val EXTRA_OPEN_CALLER_DETAIL = "extra_open_caller_detail"
        const val EXTRA_SHORTCUT = "extra_shortcut"
        const val SHORTCUT_OPEN_DIALPAD = "open_dialpad"
        const val SHORTCUT_VIEW_CONTACTS = "view_contacts"
        const val SHORTCUT_VIEW_MESSAGES = "view_messages"
        const val SHORTCUT_BLOCK_SETTING = "block_setting"
    }
}
