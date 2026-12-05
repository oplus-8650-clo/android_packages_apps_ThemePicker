/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.customization.picker.font.ui.viewmodel

import android.content.Context
import android.graphics.Typeface
import android.widget.Toast
import com.android.customization.picker.font.data.repository.FontPickerRepository
import com.android.customization.picker.font.data.repository.FontPickerRepository.FontOption
import com.android.customization.picker.font.data.repository.FontPickerRepository.FontOptions
import com.android.themepicker.R
import com.android.wallpaper.picker.common.text.ui.viewmodel.Text
import com.android.wallpaper.picker.option.ui.viewmodel.OptionItemViewModel2
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

class FontPickerViewModel
@AssistedInject
constructor(
    @ApplicationContext private val context: Context,
    private val repository: FontPickerRepository,
    @Assisted private val viewModelScope: CoroutineScope,
) {
    private val fontOptions = MutableStateFlow<FontOptions?>(null)
    private val fonts =
        fontOptions
            .onSubscription { fontOptions.value = repository.loadOptions() }
            .filterNotNull()
            .shareIn(viewModelScope, SharingStarted.Lazily, 1)

    val isFontCustomizationAvailable = fonts.map { it.options.size > 1 }.distinctUntilChanged()
    val appliedFont = fonts.map { it.appliedFont }.distinctUntilChanged()

    private val pendingFont = MutableStateFlow<FontOption?>(null)
    val previewFont = combine(appliedFont, pendingFont) { applied, pending -> pending ?: applied }

    val fontItems: Flow<List<OptionItemViewModel2<Typeface>>> =
        fonts
            .distinctUntilChanged { previous, current -> previous.options == current.options }
            .map { catalog ->
                catalog.options.map { font ->
                    val isSelected =
                        combine(fonts, pendingFont) { current, pending ->
                                if (pending != null) font == pending
                                else font.packageName == current.appliedPackage
                            }
                            .stateIn(
                                viewModelScope,
                                SharingStarted.WhileSubscribed(),
                                font.packageName == catalog.appliedPackage,
                            )
                    OptionItemViewModel2(
                        key = MutableStateFlow(font.packageName.orEmpty()),
                        payload = font.headline,
                        text = Text.Loaded(font.label),
                        isSelected = isSelected,
                        onClicked =
                            isSelected.map { if (it) null else ({ pendingFont.value = font }) },
                    )
                }
            }
            .shareIn(viewModelScope, SharingStarted.Lazily, 1)

    val onApply: Flow<(suspend () -> Boolean)?> =
        combine(fonts, pendingFont) { catalog, pending ->
            if (pending == null || pending.packageName == catalog.appliedPackage) {
                null
            } else {
                {
                    val applied = repository.apply(pending)
                    if (applied) {
                        fontOptions.update { it?.copy(appliedPackage = pending.packageName) }
                    } else {
                        Toast.makeText(context, R.string.font_apply_error, Toast.LENGTH_SHORT).show()
                    }
                    applied
                }
            }
        }

    fun resetPreview() {
        pendingFont.value = null
    }

    @ViewModelScoped
    @AssistedFactory
    interface Factory {
        fun create(viewModelScope: CoroutineScope): FontPickerViewModel
    }
}
