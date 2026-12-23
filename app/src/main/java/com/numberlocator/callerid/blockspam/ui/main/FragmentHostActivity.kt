package com.numberlocator.callerid.blockspam.ui.main

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.ads.AdsManager
import com.numberlocator.callerid.blockspam.databinding.ActivityFragmentHostBinding
import com.numberlocator.callerid.blockspam.util.LocaleHelper

abstract class FragmentHostActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFragmentHostBinding
    private var isLeavingWithAd = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    protected abstract fun screenTitle(): String
    protected abstract fun createContentFragment(): Fragment
    protected open fun shouldShowBottomBanner(): Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFragmentHostBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.hostToolbar.title = screenTitle()
        binding.hostToolbar.setNavigationOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val child = supportFragmentManager.findFragmentById(R.id.hostFragmentContainer)
                if (child is SettingsFragment && child.navigateBackIfInSubSection()) {
                    return
                }
                if (isLeavingWithAd) return
                isLeavingWithAd = true
                AdsManager.showInterBack(this@FragmentHostActivity) {
                    finish()
                }
            }
        })

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.hostFragmentContainer, createContentFragment())
                .commit()
        }

        if (shouldShowBottomBanner()) {
            AdsManager.showBannerAll(this, binding.frAdsBannerAll)
        }
    }

    override fun onDestroy() {
        if (shouldShowBottomBanner()) {
            AdsManager.destroyBanner(this)
        }
        super.onDestroy()
    }

    fun updateHostTitle(title: String) {
        if (::binding.isInitialized) {
            binding.hostToolbar.title = title
        }
    }
}

class BlockSpamActivity : FragmentHostActivity() {
    override fun screenTitle(): String = getString(R.string.block_activity_title)
    override fun createContentFragment(): Fragment = BlockSpamFragment.newInstance(
        openBlockSettings = intent.getBooleanExtra(EXTRA_OPEN_BLOCK_SETTINGS, false)
    )

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_BLOCK_SETTINGS, false)) {
            (supportFragmentManager.findFragmentById(R.id.hostFragmentContainer) as? BlockSpamFragment)
                ?.openBlockSettingsTab()
        }
    }

    companion object {
        const val EXTRA_OPEN_BLOCK_SETTINGS = "extra_open_block_settings"

        fun createIntent(context: Context, openBlockSettings: Boolean = false): Intent {
            return Intent(context, BlockSpamActivity::class.java).apply {
                putExtra(EXTRA_OPEN_BLOCK_SETTINGS, openBlockSettings)
            }
        }
    }
}

class SettingsActivity : FragmentHostActivity() {
    override fun screenTitle(): String = getString(R.string.settings_title)
    override fun createContentFragment(): Fragment = SettingsFragment()
    override fun shouldShowBottomBanner(): Boolean = true
}
