package com.mindurset.app.ui.navigation

object Routes {
    const val LOGIN = "login"
    const val REGISTER = "register"
    const val DASHBOARD = "dashboard"
    const val ACTION = "action"
    const val CHECK_IN = "checkin"
    const val ARG_EMOTION = "emotion"
    const val REFLECTION_LIST = "reflection_list"
    const val REFLECTION_FORM = "reflection_form"
    const val REFLECTION_DETAIL = "reflection_detail"

    const val ARG_ENTRY_ID = "entryId"

    const val THERAPY = "therapy"
    const val REFRAME = "reframe"
    const val CRISIS = "crisis"
    const val ARG_LEVEL = "level"
    const val ARG_FRIEND = "friend"
    const val CONSENT = "consent"
    const val ONBOARDING = "onboarding"
    const val COMPANION = "companion"
    const val PROFILE = "profile"
    const val PROFILE_EDIT = "profile_edit"
    const val COUNSELLOR_SUMMARY = "counsellor_summary"
    const val SETTINGS = "settings"
    const val DATA_CONSENT = "data_consent"
    const val ENCRYPTED_BACKUP = "encrypted_backup"
    const val MEMORY = "memory"
    const val ABOUT = "about"
    const val LICENCES = "licences"

    const val CHECK_IN_ROUTE = "$CHECK_IN?$ARG_EMOTION={$ARG_EMOTION}"
    const val CRISIS_ROUTE = "$CRISIS?$ARG_LEVEL={$ARG_LEVEL}&$ARG_FRIEND={$ARG_FRIEND}"
    const val REFLECTION_FORM_ROUTE = "$REFLECTION_FORM?$ARG_ENTRY_ID={$ARG_ENTRY_ID}"
    const val REFLECTION_DETAIL_ROUTE = "$REFLECTION_DETAIL/{$ARG_ENTRY_ID}"

    /** Carries the emotion picked on the home card so the check-in opens already selected. */
    fun checkIn(emotion: String? = null): String = if (emotion == null) CHECK_IN else "$CHECK_IN?$ARG_EMOTION=$emotion"

    /**
     * The crisis card renders differently for an ambiguous signal than for direct intent, and speaks
     * to the person at risk unless [thirdParty] says the sentence was about someone else.
     */
    fun crisis(level: String? = null, thirdParty: Boolean = false): String = when {
        level == null -> CRISIS
        thirdParty -> "$CRISIS?$ARG_LEVEL=$level&$ARG_FRIEND=true"
        else -> "$CRISIS?$ARG_LEVEL=$level"
    }

    fun reflectionForm(entryId: String? = null): String =
        if (entryId == null) REFLECTION_FORM else "$REFLECTION_FORM?$ARG_ENTRY_ID=$entryId"

    fun reflectionDetail(entryId: String): String = "$REFLECTION_DETAIL/$entryId"

    val topLevelDestinations: List<String> = listOf(DASHBOARD, THERAPY, COMPANION, PROFILE)

    fun isTopLevel(route: String?): Boolean = route != null && route in topLevelDestinations
}
