package com.example

/**
 * AdConfig - Centralized Start.io (StartApp) In-App SDK configuration for Order Master.
 */
object AdConfig {
    /** Start.io Application ID */
    const val STARTIO_APP_ID = "210550153"

    /** Enable Start.io test ads strictly in DEBUG builds */
    val isTestAdsEnabled: Boolean
        get() = BuildConfig.DEBUG
}
