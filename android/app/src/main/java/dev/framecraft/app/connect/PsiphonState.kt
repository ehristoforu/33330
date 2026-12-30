package dev.framecraft.app.connect

data class PsiphonUiState(
    val starting: Boolean = false,
    val connected: Boolean = false,
    val socksPort: Int = 0,
    val protocol: String = "",
    val exitRegion: String = "",
    val error: String = "",
    val availableRegions: List<String> = emptyList(),
    val rung: String = "",
)
