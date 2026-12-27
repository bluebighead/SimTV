package com.simtv.app.model

data class Channel(
    val number: Int,
    val name: String,
    val group: String,
    val urls: List<String>,
    val logo: String? = null
) {
    val key: String get() = "$group|$name"
}
