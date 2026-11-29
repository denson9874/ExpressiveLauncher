package app.lawnchair.smartspace.model

import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle

data class SmartspaceTarget(
    val id: String,
    val headerAction: SmartspaceAction? = null,
    val baseAction: SmartspaceAction? = null,
    val score: Float = 0f,
    val featureType: FeatureType,
    /** A daily message shown on the date card's second line, after any weather. */
    val glanceMessage: CharSequence? = null,
) {

    enum class FeatureType {
        FEATURE_UNDEFINED,
        FEATURE_WEATHER,
        FEATURE_CALENDAR,
        FEATURE_COMMUTE_TIME,
        FEATURE_FLIGHT,
        FEATURE_TIPS,
        FEATURE_REMINDER,
        FEATURE_ALARM,
        FEATURE_ONBOARDING,
        FEATURE_SPORTS,
        FEATURE_WEATHER_ALERT,
        FEATURE_CONSENT,
        FEATURE_STOCK_PRICE_CHANGE,
        FEATURE_SHOPPING_LIST,
        FEATURE_LOYALTY_CARD,
        FEATURE_MEDIA,
        FEATURE_BEDTIME_ROUTINE,
        FEATURE_FITNESS_TRACKING,
        FEATURE_ETA_MONITORING,
        FEATURE_MISSED_CALL,
        FEATURE_PACKAGE_TRACKING,
        FEATURE_TIMER,
        FEATURE_STOPWATCH,
        FEATURE_UPCOMING_ALARM,
        FEATURE_GAS_STATION_PAYMENT,
        FEATURE_PAIRED_DEVICE_STATE,
        FEATURE_DRIVING_MODE,
        FEATURE_SLEEP_SUMMARY,
        FEATURE_FLASHLIGHT,
        FEATURE_TIME_TO_LEAVE,
        FEATURE_DOORBELL,
        FEATURE_MEDIA_RESUME,
        FEATURE_CROSS_DEVICE_TIMER,
        FEATURE_SEVERE_WEATHER_ALERT,
        FEATURE_HOLIDAY_ALARM,
        FEATURE_SAFETY_CHECK,
        FEATURE_MEDIA_HEADS_UP,
        FEATURE_STEP_COUNTING,
        FEATURE_EARTHQUAKE_ALERT,
        FEATURE_STEP_DATE,
        FEATURE_BLAZE_BUILD_PROGRESS,
        FEATURE_EARTHQUAKE_OCCURRED,
    }
}

internal fun areSmartspaceTargetsEquivalent(
    old: List<SmartspaceTarget>,
    new: List<SmartspaceTarget>,
): Boolean {
    if (old === new) return true
    if (old.size != new.size) return false
    for (i in old.indices) {
        if (!areSmartspaceTargetsEquivalent(old[i], new[i])) return false
    }
    return true
}

internal fun areSmartspaceTargetsEquivalent(
    a: SmartspaceTarget,
    b: SmartspaceTarget,
): Boolean {
    if (a === b) return true
    return a.id == b.id &&
        a.featureType == b.featureType &&
        a.score == b.score &&
        charSequencesEqual(a.glanceMessage, b.glanceMessage) &&
        areSmartspaceActionsEquivalent(a.headerAction, b.headerAction) &&
        areSmartspaceActionsEquivalent(a.baseAction, b.baseAction)
}

internal fun areSmartspaceActionsEquivalent(
    a: SmartspaceAction?,
    b: SmartspaceAction?,
): Boolean {
    if (a === b) return true
    if (a == null || b == null) return false
    return a.id == b.id &&
        charSequencesEqual(a.title, b.title) &&
        charSequencesEqual(a.subtitle, b.subtitle) &&
        charSequencesEqual(a.contentDescription, b.contentDescription) &&
        areIconsEquivalent(a.icon, b.icon) &&
        areIntentsEquivalent(a.intent, b.intent) &&
        a.pendingIntent == b.pendingIntent &&
        (a.onClick != null) == (b.onClick != null) &&
        areBundlesEquivalent(a.extras, b.extras)
}

private fun charSequencesEqual(a: CharSequence?, b: CharSequence?): Boolean {
    if (a === b) return true
    if (a == null || b == null) return false
    return a.toString() == b.toString()
}

private fun areIconsEquivalent(a: Icon?, b: Icon?): Boolean {
    if (a === b) return true
    if (a == null || b == null) return false
    if (a.type != b.type) return false
    return when (a.type) {
        Icon.TYPE_RESOURCE -> a.resPackage == b.resPackage && a.resId == b.resId
        Icon.TYPE_URI, Icon.TYPE_URI_ADAPTIVE_BITMAP -> a.uri == b.uri
        else -> false
    }
}

private fun areIntentsEquivalent(a: Intent?, b: Intent?): Boolean {
    if (a === b) return true
    if (a == null || b == null) return false
    return a.filterEquals(b) &&
        a.flags == b.flags &&
        areBundlesEquivalent(a.extras, b.extras)
}

@Suppress("DEPRECATION")
private fun areBundlesEquivalent(a: Bundle?, b: Bundle?): Boolean {
    if (a === b) return true
    if (a == null || b == null) {
        return (a?.isEmpty ?: true) && (b?.isEmpty ?: true)
    }
    if (a.size() != b.size()) return false
    for (key in a.keySet()) {
        if (!b.containsKey(key)) return false
        val valueA = a.get(key)
        val valueB = b.get(key)
        val equal = when {
            valueA === valueB -> true
            valueA is Bundle && valueB is Bundle -> areBundlesEquivalent(valueA, valueB)
            else -> valueA == valueB
        }
        if (!equal) return false
    }
    return true
}
