/*
 * Copyright (C) 2025 The Android Open Source Project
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

package com.android.launcher3.deviceprofile

import android.content.res.Resources
import android.graphics.Point
import android.util.DisplayMetrics
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.Utilities.getIconVisibleSizePx
import com.android.launcher3.Utilities.getNormalizedIconDrawablePadding
import com.android.launcher3.Utilities.pxFromSp
import com.android.launcher3.responsive.CalculatedCellSpec
import com.android.launcher3.responsive.CalculatedResponsiveSpec
import com.android.launcher3.testing.shared.ResourceUtils.pxFromDp
import com.android.launcher3.util.CellContentDimensions
import com.android.launcher3.util.IconSizeSteps
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class AllAppsProfile(
    val borderSpacePx: Point,
    val cellHeightPx: Int,
    val iconSizePx: Int,
    val iconTextSizePx: Float,
    val iconDrawablePaddingPx: Int,
    val maxAllAppsTextLineCount: Int,
    val cellWidthPx: Int,
) {

    /**
     * Return a new AllAppsProfile with cellHeightPx changed. This function is needed for the java
     * code.
     */
    fun copyWithCellHeightPx(newCellHeightPx: Int): AllAppsProfile {
        return copy(cellHeightPx = newCellHeightPx)
    }

    companion object Factory {

        @JvmStatic
        fun applyCellHeightOverrides(
            baseCellHeightPx: Int,
            cellContentHeightPx: Int,
            availableHeightPx: Int,
            targetRows: Int,
            cellHeightMultiplier: Float,
        ): Int {
            val rowBaseHeightPx = if (targetRows > 0 && availableHeightPx > 0) {
                availableHeightPx / targetRows
            } else {
                baseCellHeightPx
            }
            val safeMultiplier = if (cellHeightMultiplier.isFinite() && cellHeightMultiplier > 0f) {
                cellHeightMultiplier
            } else {
                1f
            }
            val scaledHeightPx = if (safeMultiplier == 1f) {
                rowBaseHeightPx
            } else {
                (rowBaseHeightPx * safeMultiplier).roundToInt()
            }
            return max(cellContentHeightPx, scaledHeightPx)
        }

        private fun calculateAllAppsBorderSpacePx(
            inv: InvariantDeviceProfile,
            metric: DisplayMetrics,
            typeIndex: Int,
            scale: Float,
        ) =
            Point(
                pxFromDp(inv.allAppsBorderSpaces[typeIndex].x, metric, scale),
                pxFromDp(inv.allAppsBorderSpaces[typeIndex].y, metric, scale),
            )

        @JvmOverloads
        fun createAllAppsProfileScalableGrid(
            inv: InvariantDeviceProfile,
            metric: DisplayMetrics,
            typeIndex: Int,
            scale: Float,
            iconSizePx: Int,
            iconDrawablePaddingOriginalPx: Int,
            cellHeightMultiplier: Float = 1f,
            availableHeightPx: Int = 0,
            targetRows: Int = 0,
        ): AllAppsProfile {
            val allAppsBorderSpacePx = calculateAllAppsBorderSpacePx(inv, metric, typeIndex, scale)
            val rawCellHeightPx =
                pxFromDp(inv.allAppsCellSize[typeIndex].y, metric) + allAppsBorderSpacePx.y
            var allAppsIconSizePx = pxFromDp(inv.allAppsIconSize[typeIndex], metric)
            val allAppsIconTextSizePx =
                pxFromSp(inv.allAppsIconTextSize[typeIndex], metric).toFloat()
            val allAppsIconDrawablePaddingPx =
                max(
                    0,
                    (iconDrawablePaddingOriginalPx -
                        ((iconSizePx - getIconVisibleSizePx(iconSizePx)) / 2)),
                )
            var allAppsCellWidthPx = pxFromDp(inv.allAppsCellSize[typeIndex].x, metric, scale)

            if (allAppsCellWidthPx < allAppsIconSizePx) {
                // If allAppsCellWidth no longer fit allAppsIconSize, reduce allAppsBorderSpace to
                // make allAppsCellWidth bigger.
                val numBorders: Int = inv.numAllAppsColumns - 1
                val extraWidthRequired: Int =
                    (allAppsIconSizePx - allAppsCellWidthPx) * inv.numAllAppsColumns
                if (allAppsBorderSpacePx.x * numBorders >= extraWidthRequired) {
                    allAppsCellWidthPx = allAppsIconSizePx
                    allAppsBorderSpacePx.x -= extraWidthRequired / numBorders
                } else {
                    // If it still doesn't fit, set allAppsBorderSpace to 0 and distribute the space
                    // for allAppsCellWidth, and reduce allAppsIconSize.
                    allAppsCellWidthPx =
                        (allAppsCellWidthPx * inv.numAllAppsColumns +
                            allAppsBorderSpacePx.x * numBorders) / inv.numAllAppsColumns
                    allAppsIconSizePx =
                        min(allAppsIconSizePx.toDouble(), allAppsCellWidthPx.toDouble()).toInt()
                    allAppsBorderSpacePx.x = 0
                }
            }

            val cellContentHeight: Int =
                (allAppsIconSizePx +
                    Utilities.calculateTextHeight(allAppsIconTextSizePx) +
                    allAppsBorderSpacePx.y)
            val allAppsCellHeightPx = applyCellHeightOverrides(
                baseCellHeightPx = max(rawCellHeightPx, cellContentHeight),
                cellContentHeightPx = cellContentHeight,
                availableHeightPx = availableHeightPx,
                targetRows = targetRows,
                cellHeightMultiplier = cellHeightMultiplier,
            )

            return AllAppsProfile(
                borderSpacePx = allAppsBorderSpacePx,
                cellHeightPx = allAppsCellHeightPx,
                iconSizePx = allAppsIconSizePx,
                iconTextSizePx = allAppsIconTextSizePx,
                iconDrawablePaddingPx = allAppsIconDrawablePaddingPx,
                maxAllAppsTextLineCount = 1,
                cellWidthPx = allAppsCellWidthPx,
            )
        }

        @JvmOverloads
        fun createAllAppsProfileNonScalable(
            res: Resources,
            inv: InvariantDeviceProfile,
            metric: DisplayMetrics,
            typeIndex: Int,
            scale: Float,
            cellHeightMultiplier: Float = 1f,
            availableHeightPx: Int = 0,
            targetRows: Int = 0,
        ): AllAppsProfile {
            val allAppsBorderSpacePx = calculateAllAppsBorderSpacePx(inv, metric, typeIndex, scale)
            val allAppsIconSizePx = max(1, pxFromDp(inv.allAppsIconSize[typeIndex], metric, scale))
            val allAppsIconDrawablePaddingPx =
                res.getDimensionPixelSize(R.dimen.all_apps_icon_drawable_padding)
            val allAppsIconTextSizePx =
                (pxFromSp(inv.allAppsIconTextSize[typeIndex], metric).toFloat() * scale)
                    .toInt()
                    .toFloat()
            val rawCellHeightPx =
                pxFromDp(inv.allAppsCellSize.get(typeIndex).y, metric) + allAppsBorderSpacePx.y
            val cellContentHeight =
                allAppsIconSizePx +
                    allAppsIconDrawablePaddingPx +
                    Utilities.calculateTextHeight(allAppsIconTextSizePx)
            return AllAppsProfile(
                borderSpacePx = allAppsBorderSpacePx,
                cellHeightPx = applyCellHeightOverrides(
                    baseCellHeightPx = max(rawCellHeightPx, cellContentHeight),
                    cellContentHeightPx = cellContentHeight,
                    availableHeightPx = availableHeightPx,
                    targetRows = targetRows,
                    cellHeightMultiplier = cellHeightMultiplier,
                ),
                iconSizePx = allAppsIconSizePx,
                iconTextSizePx = allAppsIconTextSizePx,
                iconDrawablePaddingPx = allAppsIconDrawablePaddingPx,
                maxAllAppsTextLineCount = 1,
                cellWidthPx = allAppsIconSizePx + (2 * allAppsIconDrawablePaddingPx),
            )
        }

        @JvmOverloads
        fun createAllAppsWithResponsive(
            responsiveAllAppsCellSpec: CalculatedCellSpec,
            responsiveAllAppsWidthSpec: CalculatedResponsiveSpec,
            responsiveAllAppsHeightSpec: CalculatedResponsiveSpec,
            iconSizeSteps: IconSizeSteps,
            isVerticalBarLayout: Boolean,
            allAppsIconSizeFactor: Float = 1f,
            allAppsIconTextSizeFactor: Float = 1f,
            allAppsCellHeightMultiplier: Float = 1f,
            availableHeightPx: Int = responsiveAllAppsHeightSpec.availableSpace,
            targetRows: Int = 0,
        ): AllAppsProfile {
            var allAppsIconSizePx =
                (responsiveAllAppsCellSpec.iconSize * allAppsIconSizeFactor).roundToInt()
            var allAppsIconTextSizePx: Float =
                responsiveAllAppsCellSpec.iconTextSize * allAppsIconTextSizeFactor
            var allAppsIconDrawablePaddingPx =
                if (allAppsIconTextSizeFactor == 0f) 0
                else
                    getNormalizedIconDrawablePadding(
                        allAppsIconSizePx,
                        responsiveAllAppsCellSpec.iconDrawablePadding,
                    )
            var maxAllAppsTextLineCount =
                if (allAppsIconTextSizeFactor == 0f) 0
                else responsiveAllAppsCellSpec.iconTextMaxLineCount
            val allAppsBorderSpacePx =
                Point(responsiveAllAppsWidthSpec.gutterPx, responsiveAllAppsHeightSpec.gutterPx)
            var allAppsCellHeightPx = if (targetRows > 0 && availableHeightPx > 0) {
                max(0, (availableHeightPx / targetRows) - responsiveAllAppsHeightSpec.gutterPx)
            } else {
                responsiveAllAppsHeightSpec.cellSizePx
            }
            var allAppsCellWidthPx = responsiveAllAppsWidthSpec.cellSizePx

            // Reduce the size of the app icon if it doesn't fit
            if (allAppsCellWidthPx < allAppsIconSizePx) {
                // get a smaller icon size
                allAppsIconSizePx = iconSizeSteps.getIconSmallerThan(allAppsCellWidthPx)
            }

            val cellContentDimensions =
                CellContentDimensions(
                    allAppsIconSizePx,
                    allAppsIconDrawablePaddingPx,
                    allAppsIconTextSizePx.toInt(),
                    maxAllAppsTextLineCount,
                )
            if (allAppsCellHeightPx < cellContentDimensions.getCellContentHeight()) {
                if (allAppsIconSizeFactor > 1f) {
                    allAppsCellHeightPx = cellContentDimensions.getCellContentHeight()
                } else if (isVerticalBarLayout) {
                    if (allAppsCellHeightPx < allAppsIconSizePx) {
                        cellContentDimensions.iconSizePx =
                            iconSizeSteps.getIconSmallerThan(allAppsCellHeightPx)
                    }
                } else {
                    cellContentDimensions.resizeToFitCellHeight(allAppsCellHeightPx, iconSizeSteps)
                }
                allAppsIconSizePx = cellContentDimensions.iconSizePx
                allAppsIconDrawablePaddingPx = cellContentDimensions.iconDrawablePaddingPx
                allAppsIconTextSizePx = cellContentDimensions.iconTextSizePx.toFloat()
                maxAllAppsTextLineCount = cellContentDimensions.maxLineCount
            }

            allAppsCellHeightPx += responsiveAllAppsHeightSpec.gutterPx

            val allAppsProfile =
                AllAppsProfile(
                    borderSpacePx = allAppsBorderSpacePx,
                    cellHeightPx = allAppsCellHeightPx,
                    iconSizePx = allAppsIconSizePx,
                    iconTextSizePx = allAppsIconTextSizePx,
                    iconDrawablePaddingPx = allAppsIconDrawablePaddingPx,
                    maxAllAppsTextLineCount = maxAllAppsTextLineCount,
                    cellWidthPx = allAppsCellWidthPx,
                )

            val baseProfile = when {
                isVerticalBarLayout -> autoResizeAllAppsCells(allAppsProfile)
                else -> allAppsProfile
            }
            val overriddenHeightPx = applyCellHeightOverrides(
                baseCellHeightPx = baseProfile.cellHeightPx,
                cellContentHeightPx = cellContentDimensions.getCellContentHeight(),
                availableHeightPx = availableHeightPx,
                targetRows = targetRows,
                cellHeightMultiplier = allAppsCellHeightMultiplier,
            )
            return if (overriddenHeightPx == baseProfile.cellHeightPx) {
                baseProfile
            } else {
                baseProfile.copy(cellHeightPx = overriddenHeightPx)
            }
        }

        /** Re-computes the all-apps cell size to be independent of workspace */
        fun autoResizeAllAppsCells(allAppsProfile: AllAppsProfile): AllAppsProfile {
            val textHeight: Int =
                Utilities.calculateTextHeight(allAppsProfile.iconTextSizePx) *
                    allAppsProfile.maxAllAppsTextLineCount
            return allAppsProfile.copy(
                cellHeightPx =
                    allAppsProfile.iconSizePx +
                        allAppsProfile.iconDrawablePaddingPx +
                        textHeight +
                        (textHeight * 2)
            )
        }

        @JvmOverloads
        fun createAllAppsProfile(
            res: Resources,
            inv: InvariantDeviceProfile,
            metric: DisplayMetrics,
            isScalableGrid: Boolean,
            typeIndex: Int,
            scale: Float,
            iconSizePx: Int,
            iconDrawablePaddingOriginalPx: Int,
            cellHeightMultiplier: Float = 1f,
            availableHeightPx: Int = 0,
            targetRows: Int = 0,
        ) =
            when {
                isScalableGrid -> {
                    createAllAppsProfileScalableGrid(
                        inv = inv,
                        metric = metric,
                        typeIndex = typeIndex,
                        scale = scale,
                        iconSizePx = iconSizePx,
                        iconDrawablePaddingOriginalPx = iconDrawablePaddingOriginalPx,
                        cellHeightMultiplier = cellHeightMultiplier,
                        availableHeightPx = availableHeightPx,
                        targetRows = targetRows,
                    )
                }

                else -> {
                    createAllAppsProfileNonScalable(
                        res = res,
                        inv = inv,
                        metric = metric,
                        typeIndex = typeIndex,
                        scale = scale,
                        cellHeightMultiplier = cellHeightMultiplier,
                        availableHeightPx = availableHeightPx,
                        targetRows = targetRows,
                    )
                }
            }
    }
}
