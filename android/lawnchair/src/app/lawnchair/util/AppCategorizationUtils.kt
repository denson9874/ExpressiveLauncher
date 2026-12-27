package app.lawnchair.util

import android.content.Context
import android.content.pm.ApplicationInfo
import app.lawnchair.flowerpot.Flowerpot
import com.android.launcher3.R
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.util.ApplicationInfoWrapper

/**
 * Resolves a localized display label for a native Android [ApplicationInfo.category] constant,
 * or returns null for [ApplicationInfo.CATEGORY_UNDEFINED] / unrecognized values.
 */
fun resolveNativeCategoryLabel(
    category: Int,
    context: Context,
): String? = when (category) {
    ApplicationInfo.CATEGORY_GAME -> context.getString(R.string.category_games)
    ApplicationInfo.CATEGORY_AUDIO -> context.getString(R.string.category_audio)
    ApplicationInfo.CATEGORY_VIDEO -> context.getString(R.string.category_video)
    ApplicationInfo.CATEGORY_IMAGE -> context.getString(R.string.category_photography)
    ApplicationInfo.CATEGORY_SOCIAL -> context.getString(R.string.category_social)
    ApplicationInfo.CATEGORY_NEWS -> context.getString(R.string.category_news)
    ApplicationInfo.CATEGORY_MAPS -> context.getString(R.string.category_maps)
    ApplicationInfo.CATEGORY_PRODUCTIVITY -> context.getString(R.string.category_productivity)
    ApplicationInfo.CATEGORY_ACCESSIBILITY -> context.getString(R.string.category_accessibility)
    else -> null
}

internal fun resolveInstalledAppCategory(
    packageName: String,
    context: Context,
): Int = runCatching {
    context.packageManager.getApplicationInfo(packageName, 0).category
}.getOrDefault(ApplicationInfo.CATEGORY_UNDEFINED)

/**
 * Categorizes apps using localized labels and modern Android [ApplicationInfo.category] metadata,
 * with Google Apps / System Apps grouping and Flowerpot fallback for untagged packages.
 */
fun categorizeAppsWithSystemAndGoogle(
    apps: List<AppInfo>,
    context: Context,
): Map<String, List<AppInfo>> = categorizeAppsWithSystemAndGoogle(
    apps = apps,
    context = context,
    isSystemApp = { app ->
        val intent = app.intent
        intent != null && ApplicationInfoWrapper(context, intent).isSystem()
    },
    nativeCategoryResolver = { packageName ->
        resolveInstalledAppCategory(packageName, context)
    },
    flowerpotFallback = { remaining ->
        Flowerpot.Manager.getInstance(context).categorizeApps(remaining)
    },
)

/**
 * Resolves a single app's localized category name, or null if no category could be determined.
 */
fun categorizeSingleApp(
    app: AppInfo,
    context: Context,
): String? {
    val categorized = categorizeAppsWithSystemAndGoogle(listOf(app), context)
    return categorized.entries.firstOrNull { (_, list) -> list.isNotEmpty() }?.key
}

internal fun categorizeAppsWithSystemAndGoogle(
    apps: List<AppInfo>,
    context: Context,
    isSystemApp: (AppInfo) -> Boolean,
    nativeCategoryResolver: (String) -> Int,
    flowerpotFallback: (List<AppInfo>) -> Map<String, List<AppInfo>>,
): Map<String, List<AppInfo>> {
    val googleLabel = context.getString(R.string.category_google_apps)
    val systemLabel = context.getString(R.string.category_system_apps)
    val othersLabel = context.getString(R.string.others_category_label)

    val googleApps = mutableListOf<AppInfo>()
    val systemApps = mutableListOf<AppInfo>()
    val nativeBuckets = mutableMapOf<String, MutableList<AppInfo>>()
    val unclassifiedApps = mutableListOf<AppInfo>()

    apps.forEach { app ->
        val packageName = app.targetPackage ?: return@forEach
        when {
            packageName.startsWith("com.google.") -> googleApps.add(app)
            isSystemApp(app) -> systemApps.add(app)
            else -> {
                val nativeLabel = resolveNativeCategoryLabel(nativeCategoryResolver(packageName), context)
                if (nativeLabel != null) {
                    nativeBuckets.getOrPut(nativeLabel) { mutableListOf() }.add(app)
                } else {
                    unclassifiedApps.add(app)
                }
            }
        }
    }

    if (unclassifiedApps.isNotEmpty()) {
        val fallbackCategories = flowerpotFallback(unclassifiedApps)
        val matchedKeys = mutableSetOf<String>()
        fallbackCategories.forEach { (category, matchedApps) ->
            val normalizedCategory =
                if (category.equals("Other", ignoreCase = true)) othersLabel else category
            matchedApps.forEach { app ->
                val key = app.toComponentKey().toString()
                if (matchedKeys.add(key)) {
                    nativeBuckets.getOrPut(normalizedCategory) { mutableListOf() }.add(app)
                }
            }
        }
        val remaining = unclassifiedApps.filter { it.toComponentKey().toString() !in matchedKeys }
        if (remaining.isNotEmpty()) {
            nativeBuckets.getOrPut(othersLabel) { mutableListOf() }.addAll(remaining)
        }
    }

    val finalCategorizedApps = LinkedHashMap<String, List<AppInfo>>()
    if (systemApps.isNotEmpty()) {
        finalCategorizedApps[systemLabel] = systemApps
    }
    if (googleApps.isNotEmpty()) {
        finalCategorizedApps[googleLabel] = googleApps
    }

    val otherBucket = nativeBuckets.remove(othersLabel)
    nativeBuckets.keys.sorted().forEach { category ->
        val list = nativeBuckets[category]
        if (!list.isNullOrEmpty()) {
            finalCategorizedApps[category] = list
        }
    }
    if (!otherBucket.isNullOrEmpty()) {
        finalCategorizedApps[othersLabel] = otherBucket
    }

    return finalCategorizedApps
}
