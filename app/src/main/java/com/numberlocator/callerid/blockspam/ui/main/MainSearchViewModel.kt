package com.numberlocator.callerid.blockspam.ui.main

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class MainSearchViewModel : ViewModel() {
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _callsFilterTrigger = MutableStateFlow(0)
    val callsFilterTrigger: StateFlow<Int> = _callsFilterTrigger.asStateFlow()

    private val _contactsFilterTrigger = MutableStateFlow<Pair<Int, String>?>(null)
    val contactsFilterTrigger: StateFlow<Pair<Int, String>?> = _contactsFilterTrigger.asStateFlow()

    private var seq = 0

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun triggerCallsReminderFilter() {
        _callsFilterTrigger.value = ++seq
    }

    fun triggerContactsBirthdaysFilter() {
        _contactsFilterTrigger.value = ++seq to FILTER_BIRTHDAYS
    }

    fun triggerContactsFavoritesFilter() {
        _contactsFilterTrigger.value = ++seq to FILTER_FAVORITES
    }

    companion object {
        const val FILTER_BIRTHDAYS = "BIRTHDAYS"
        const val FILTER_FAVORITES = "FAVORITES"
    }
}
