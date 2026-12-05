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

package com.android.customization.picker.font.ui.binder

import android.graphics.Typeface
import android.view.View
import android.widget.TextView
import androidx.core.graphics.drawable.DrawableCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.customization.picker.common.ui.view.SingleRowListItemSpacing
import com.android.themepicker.R
import com.android.wallpaper.customization.ui.util.ThemePickerCustomizationOptionUtil.ThemePickerHomeCustomizationOption.FONT
import com.android.wallpaper.customization.ui.viewmodel.ThemePickerCustomizationOptionsViewModel
import com.android.wallpaper.picker.customization.ui.binder.ColorUpdateBinder
import com.android.wallpaper.picker.customization.ui.viewmodel.ColorUpdateViewModel
import com.android.wallpaper.picker.option.ui.adapter.OptionItemAdapter2
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.launch

object FontFloatingSheetBinder {
    fun bind(
        view: View,
        optionsViewModel: ThemePickerCustomizationOptionsViewModel,
        colorUpdateViewModel: ColorUpdateViewModel,
        lifecycleOwner: LifecycleOwner,
        backgroundDispatcher: CoroutineDispatcher,
    ) {
        val fontPicker = optionsViewModel.fontPickerViewModel
        val isActive = { optionsViewModel.selectedOption.value == FONT }
        val container = view.requireViewById<View>(R.id.floating_sheet_content_container)
        val headline = view.requireViewById<TextView>(R.id.font_preview_headline)
        val body = view.requireViewById<TextView>(R.id.font_preview_body)
        ColorUpdateBinder.bind(
            setColor = { DrawableCompat.setTint(DrawableCompat.wrap(container.background), it) },
            color = colorUpdateViewModel.colorSurfaceBright,
            shouldAnimate = isActive,
            lifecycleOwner = lifecycleOwner,
        )
        ColorUpdateBinder.bind(
            setColor = { headline.setTextColor(it) },
            color = colorUpdateViewModel.colorOnSurface,
            shouldAnimate = isActive,
            lifecycleOwner = lifecycleOwner,
        )
        ColorUpdateBinder.bind(
            setColor = { body.setTextColor(it) },
            color = colorUpdateViewModel.colorOnSurfaceVariant,
            shouldAnimate = isActive,
            lifecycleOwner = lifecycleOwner,
        )

        val adapter =
            OptionItemAdapter2<Typeface>(
                layoutResourceId = R.layout.font_option,
                lifecycleOwner = lifecycleOwner,
                backgroundDispatcher = backgroundDispatcher,
                bindPayload = { itemView, typeface ->
                    itemView.requireViewById<TextView>(R.id.font_option_sample).typeface = typeface
                    null
                },
                colorUpdateViewModel = WeakReference(colorUpdateViewModel),
                shouldAnimateColor = isActive,
            )
        val list = view.requireViewById<RecyclerView>(R.id.font_options)
        val layoutManager = LinearLayoutManager(view.context, RecyclerView.HORIZONTAL, false)
        list.layoutManager = layoutManager
        list.adapter = adapter
        list.addItemDecoration(
            SingleRowListItemSpacing(
                edgeItemSpacePx =
                    view.resources.getDimensionPixelSize(
                        R.dimen.floating_sheet_content_horizontal_padding
                    ),
                itemHorizontalSpacePx =
                    view.resources.getDimensionPixelSize(
                        R.dimen.floating_sheet_grid_list_item_horizontal_space
                    ),
            )
        )

        lifecycleOwner.lifecycleScope.launch {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    fontPicker.previewFont.collect {
                        headline.typeface = it.headline
                        body.typeface = it.body
                    }
                }
                launch {
                    fontPicker.fontItems.collect { options ->
                        adapter.setItems(options) {
                            val selected = options.indexOfFirst { it.isSelected.value }
                            if (selected >= 0 && layoutManager.findViewByPosition(selected) == null) {
                                layoutManager.scrollToPosition(selected)
                            }
                        }
                    }
                }
            }
        }
    }
}
