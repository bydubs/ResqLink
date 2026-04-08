package com.rescuecircle.model

/** GPS snapshot stored locally in SharedPreferences as offline cache. */
data class LocationModel(
    val latitude:  Double = 0.0,
    val longitude: Double = 0.0,
    val accuracy:  Float  = 0f,
    val timestamp: Long   = 0L
)
