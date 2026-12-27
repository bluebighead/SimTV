package com.simtv.app.model

data class Channel(
    val number: Int,
    val name: String,
    val group: String,
    val urls: List<String>,
    val logo: String? = null,
    val qualities: List<Int> = emptyList()
) {
    val key: String get() = "$group|$name"

    fun qualityAt(index: Int): Int = qualities.getOrElse(index) { 0 }
}
