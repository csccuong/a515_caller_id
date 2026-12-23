package com.numberlocator.callerid.blockspam.ui.main

import android.Manifest
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.databinding.FragmentContactsBinding
import com.numberlocator.callerid.blockspam.domain.model.ContactBirthday
import com.numberlocator.callerid.blockspam.domain.model.DeviceContact
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ContactsFragment : Fragment() {

    private enum class ContactTabFilter { ALL, FAVORITES, BIRTHDAYS }

    private var _binding: FragmentContactsBinding? = null
    private val binding get() = _binding!!

    private val sharedViewModel: MainSearchViewModel by activityViewModels()
    private lateinit var adapter: ContactAdapter
    private var allContacts: List<DeviceContact> = emptyList()
    private var upcomingBirthdays: List<ContactBirthday> = emptyList()
    private var currentTab = ContactTabFilter.ALL
    private var currentQuery: String = ""
    private var suppressNextFilterInter = false

    private val requestContactsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        loadContacts()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentContactsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val repo = CallerIdApplication.get().repository

        adapter = ContactAdapter(
            onClick = { contact ->
                if (contact.phoneNumber.isNotBlank()) {
                    (activity as? MainActivity)?.showLookupDialog(contact.phoneNumber)
                } else {
                    Toast.makeText(requireContext(), getString(R.string.contacts_no_phone_named, contact.name), Toast.LENGTH_SHORT).show()
                }
            },
            onDial = { contact ->
                if (contact.phoneNumber.isNotBlank()) {
                    CallActionHelper.placeCall(requireActivity(), contact.phoneNumber)
                } else {
                    Toast.makeText(requireContext(), R.string.contacts_no_phone, Toast.LENGTH_SHORT).show()
                }
            },
            onToggleFavorite = { contact ->
                val nowFav = repo.toggleFavorite(contact.phoneNumber)
                Toast.makeText(
                    requireContext(),
                    if (nowFav) getString(R.string.contacts_fav_added_named, contact.name) else getString(R.string.contacts_fav_removed),
                    Toast.LENGTH_SHORT
                ).show()
                loadContacts()
            }
        )
        binding.rvContacts.layoutManager = LinearLayoutManager(requireContext())
        binding.rvContacts.adapter = adapter

        binding.btnRequestContactsPerm.setOnClickListener {
            requestContactsLauncher.launch(Manifest.permission.READ_CONTACTS)
        }

        binding.chipGroupContactFilters.setOnCheckedStateChangeListener { _, checkedIds ->
            val nextTab = when (checkedIds.firstOrNull()) {
                R.id.chipContactsFavorites -> ContactTabFilter.FAVORITES
                R.id.chipContactsBirthdays -> ContactTabFilter.BIRTHDAYS
                else -> ContactTabFilter.ALL
            }
            if (nextTab == currentTab) return@setOnCheckedStateChangeListener
            val applyAction = {
                if (isAdded && _binding != null) {
                    currentTab = nextTab
                    applyFilter(currentQuery)
                }
            }
            if (suppressNextFilterInter) {
                suppressNextFilterInter = false
                applyAction()
            } else {
                (activity as? MainActivity)?.runWithInterHome(applyAction) ?: applyAction()
            }
        }

        binding.chipContactsSpeedDial.setOnClickListener {
            val openSpeedDial = {
                if (isAdded) {
                    startActivity(Intent(requireContext(), SpeedDialActivity::class.java))
                }
            }
            (activity as? MainActivity)?.runWithInterHome(openSpeedDial) ?: openSpeedDial()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    CallerIdApplication.get().syncManager.contactsSyncTick.collect { tick ->
                        if (tick > 0L && isAdded) loadContacts()
                    }
                }
                launch {
                    repo.favoriteNumbers.collect {
                        if (isAdded && CallerIdApplication.get().contactsDataSource.hasContactsPermission()) {
                            loadContacts()
                        }
                    }
                }
                launch {
                    sharedViewModel.searchQuery.collect { q ->
                        if (currentQuery != q) {
                            currentQuery = q
                            applyFilter(q)
                        }
                    }
                }
                launch {
                    sharedViewModel.contactsFilterTrigger.collect { event ->
                        if (event != null) {
                            suppressNextFilterInter = true
                            when (event.second) {
                                MainSearchViewModel.FILTER_BIRTHDAYS -> binding.chipContactsBirthdays.isChecked = true
                                MainSearchViewModel.FILTER_FAVORITES -> binding.chipContactsFavorites.isChecked = true
                            }
                        }
                    }
                }
            }
        }

        loadContacts()
    }

    override fun onResume() {
        super.onResume()
        CallerIdApplication.get().syncManager.refreshRegistrations()
        loadContacts()
    }

    private fun loadContacts() {
        val app = CallerIdApplication.get()
        if (!app.contactsDataSource.hasContactsPermission()) {
            binding.contactsPermissionCard.visibility = View.VISIBLE
            binding.rvContacts.visibility = View.GONE
            binding.tvContactsEmpty.visibility = View.GONE
            binding.tvContactsCount.text = getString(R.string.contacts_device_title)
            return
        }

        binding.contactsPermissionCard.visibility = View.GONE
        binding.rvContacts.visibility = View.VISIBLE
        val repo = app.repository
        val currentSettings = repo.settings.value
        adapter.updateRegion(currentSettings.defaultCountryCode, currentSettings.defaultRegionCode)

        viewLifecycleOwner.lifecycleScope.launch {
            val (mappedContacts, birthdays) = withContext(Dispatchers.IO) {
                val rawContacts = app.contactsDataSource.loadAllContacts(
                    defaultCountryCode = currentSettings.defaultCountryCode,
                    defaultRegionCode = currentSettings.defaultRegionCode
                )
                val mapped = rawContacts.map { c ->
                    c.copy(isFavorite = c.isFavorite || repo.isFavorite(c.phoneNumber))
                }
                val bdays = app.contactsDataSource.loadUpcomingBirthdays(rawContacts)
                mapped to bdays
            }
            if (!isAdded || _binding == null) return@launch
            allContacts = mappedContacts
            upcomingBirthdays = birthdays
            applyFilter(currentQuery)
        }
    }

    private fun applyFilter(query: String) {
        if (!CallerIdApplication.get().contactsDataSource.hasContactsPermission()) return
        val trimmed = query.trim().lowercase()

        val displayList: List<DeviceContact> = when (currentTab) {
            ContactTabFilter.ALL -> {
                if (trimmed.isEmpty()) allContacts
                else allContacts.filter { matchesQuery(it, trimmed) }
            }
            ContactTabFilter.FAVORITES -> {
                allContacts.filter { it.isFavorite && (trimmed.isEmpty() || matchesQuery(it, trimmed)) }
            }
            ContactTabFilter.BIRTHDAYS -> {
                upcomingBirthdays
                    .filter { trimmed.isEmpty() || it.name.lowercase().contains(trimmed) }
                    .map { b ->
                        val daysLabel = if (b.daysUntil == 0) {
                            getString(R.string.contacts_today)
                        } else {
                            getString(R.string.contacts_days_left, b.daysUntil)
                        }
                        DeviceContact(
                            id = -b.contactId - 1000L,
                            name = "${b.name} (${b.dayOfMonth}/${b.month})",
                            phoneNumber = b.phoneNumber,
                            normalizedNumber = "$daysLabel • ${b.phoneNumber.ifBlank { getString(R.string.contacts_no_phone_short) }}",
                            isFavorite = false
                        )
                    }
            }
        }

        adapter.submitContacts(displayList)
        binding.tvContactsCount.text = when (currentTab) {
            ContactTabFilter.ALL -> getString(R.string.contacts_count_all, displayList.size)
            ContactTabFilter.FAVORITES -> getString(R.string.contacts_count_fav, displayList.size)
            ContactTabFilter.BIRTHDAYS -> getString(R.string.contacts_count_bday, displayList.size)
        }

        binding.tvContactsEmpty.visibility = if (displayList.isEmpty()) View.VISIBLE else View.GONE
        binding.tvContactsEmpty.text = getString(
            when (currentTab) {
                ContactTabFilter.FAVORITES -> R.string.contacts_empty_favorites
                ContactTabFilter.BIRTHDAYS -> R.string.contacts_empty_birthdays
                ContactTabFilter.ALL -> R.string.contacts_empty_default
            }
        )
    }

    private fun matchesQuery(contact: DeviceContact, trimmed: String): Boolean {
        return contact.name.lowercase().contains(trimmed) ||
            contact.phoneNumber.contains(trimmed) ||
            contact.normalizedNumber.contains(trimmed)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
