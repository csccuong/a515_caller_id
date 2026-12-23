package com.numberlocator.callerid.blockspam.ui.main

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.databinding.ItemCountryOptionBinding
import com.numberlocator.callerid.blockspam.databinding.SheetCountryPickerBinding
import com.numberlocator.callerid.blockspam.util.CountryOption
import com.numberlocator.callerid.blockspam.util.CountryRegionHelper
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import java.util.Locale

/**
 * Searchable BottomSheet across 200+ libphonenumber regions replacing plain AlertDialog list.
 */
class CountryPickerBottomSheet : BottomSheetDialogFragment() {

    private var _binding: SheetCountryPickerBinding? = null
    private val binding get() = _binding!!

    private lateinit var allCountries: List<CountryOption>
    private lateinit var adapter: CountryAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = SheetCountryPickerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val repo = CallerIdApplication.get().repository
        val activeRegion = repo.settings.value.defaultRegionCode
        allCountries = CountryRegionHelper.getAllCountries()

        binding.tvCountrySheetTitle.text = getString(R.string.country_sheet_title_count, allCountries.size)

        adapter = CountryAdapter(activeRegion) { selected ->
            repo.updateSettings {
                it.copy(
                    defaultRegionCode = selected.regionCode,
                    defaultCountryCode = selected.callingCode
                )
            }
            parentFragmentManager.setFragmentResult(REQUEST_COUNTRY_SELECTED, Bundle())
            dismiss()
        }

        binding.rvCountryPicker.layoutManager = LinearLayoutManager(requireContext())
        binding.rvCountryPicker.adapter = adapter
        adapter.submit(allCountries)

        binding.btnSheetAutoCountry.setOnClickListener {
            val detected = CountryRegionHelper.detectDeviceRegion(requireContext())
            repo.updateSettings {
                it.copy(
                    defaultRegionCode = detected.regionCode,
                    defaultCountryCode = detected.callingCode
                )
            }
            Toast.makeText(
                requireContext(),
                getString(R.string.country_detected_toast, detected.formattedLabel()),
                Toast.LENGTH_SHORT
            ).show()
            parentFragmentManager.setFragmentResult(REQUEST_COUNTRY_SELECTED, Bundle())
            dismiss()
        }

        binding.etCountrySheetSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString()?.trim()?.lowercase(Locale.getDefault()).orEmpty()
                val filtered = if (query.isEmpty()) {
                    allCountries
                } else {
                    allCountries.filter { option ->
                        option.displayName.lowercase(Locale.getDefault()).contains(query) ||
                            option.regionCode.lowercase(Locale.US).contains(query) ||
                            option.callingCode.contains(query.removePrefix("+"))
                    }
                }
                adapter.submit(filtered)
            }
        })
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private class CountryAdapter(
        private val activeRegionCode: String,
        private val onSelect: (CountryOption) -> Unit
    ) : RecyclerView.Adapter<CountryAdapter.Holder>() {

        private var items: List<CountryOption> = emptyList()

        fun submit(newItems: List<CountryOption>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val b = ItemCountryOptionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return Holder(b, activeRegionCode, onSelect)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(items[position])
        }

        class Holder(
            private val binding: ItemCountryOptionBinding,
            private val activeRegionCode: String,
            private val onSelect: (CountryOption) -> Unit
        ) : RecyclerView.ViewHolder(binding.root) {

            fun bind(item: CountryOption) {
                binding.tvCountryIsoBadge.text = item.regionCode
                binding.tvCountryOptionName.text = item.displayName
                binding.tvCountryOptionCode.text = binding.root.context.getString(R.string.country_code_prefix, item.callingCode)
                binding.tvCountrySelectedCheck.visibility =
                    if (item.regionCode.equals(activeRegionCode, ignoreCase = true)) View.VISIBLE else View.GONE
                binding.root.setOnClickListener { onSelect(item) }
            }
        }
    }

    companion object {
        const val REQUEST_COUNTRY_SELECTED = "request_country_selected"
    }
}
