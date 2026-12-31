package dev.framecraft.app.xray

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class RayMemberState(
    val tag: String,
    val state: String = "",
    val averageMs: Int = 0,
    val selected: Boolean = false,
    val samples: Int = 0,
    val error: String = "",
)

data class RayBalancerState(
    val alive: Int = 0,
    val total: Int = 0,
    val selectedTag: String = "",
    val members: Map<String, RayMemberState> = emptyMap(),
)

object RayMonitor {
    private val _state = MutableStateFlow(RayBalancerState())
    val state: StateFlow<RayBalancerState> = _state

    fun reset() {
        _state.value = RayBalancerState()
    }

    fun onBalancer(alive: Int, total: Int) {
        _state.value = _state.value.copy(alive = alive.coerceAtLeast(0), total = total.coerceAtLeast(0))
    }

    fun onMember(member: RayMemberState) {
        val current = _state.value
        val members = current.members + (member.tag to member)
        val selected = if (member.selected) member.tag else current.selectedTag
        _state.value = current.copy(members = members, selectedTag = selected)
    }
}
