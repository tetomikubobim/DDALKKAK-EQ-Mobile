package com.ddalkkak.eq.engine

import com.ddalkkak.eq.tune.Recipe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 만드는 법(레시피)을 바꾸고 AutoEQ 를 다시 맞춤. 화면을 나가도 끝까지 함. 메인 스레드에서만 부름.
 * 계산하는 동안 또 바꾸거나 다른 화면(개인화 · 취향)에서 레시피가 바뀌면, 최신 레시피에 바꾼 것들을 차례로 다시 얹어 한 번 더 맞춤
 * → 먼저 바꾼 것도 나중에 바꾼 것도 없어지지 않음.
 */
object Refit {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val changes = HashMap<String, List<(Recipe) -> Recipe>>()

    /** 맞추는 중인 프로필 id → 바꾼 설정 (화면이 이 값을 보여 줌) */
    private val _want = MutableStateFlow<Map<String, Recipe>>(emptyMap())
    val want: StateFlow<Map<String, Recipe>> = _want.asStateFlow()
    /** 프로필 id → 마지막 결과 안내 */
    private val _notes = MutableStateFlow<Map<String, String>>(emptyMap())
    val notes: StateFlow<Map<String, String>> = _notes.asStateFlow()

    private fun profile(id: String) = AppState.profiles.value.firstOrNull { it.id == id }

    fun request(id: String, change: (Recipe) -> Recipe) {
        val base = _want.value[id] ?: profile(id)?.recipe ?: return
        val idle = id !in changes
        changes[id] = changes[id].orEmpty() + change
        _want.value += id to change(base)
        clearNote(id)
        if (idle) scope.launch { run(id) }
    }

    fun clearNote(id: String) { _notes.value -= id }

    private suspend fun run(id: String) {
        try {
            while (true) {
                val base = profile(id)?.recipe ?: break
                val todo = changes[id].orEmpty()
                val (n, res) = withContext(Dispatchers.Default) { todo.fold(base) { r, c -> c(r) }.fit() }
                val p = profile(id) ?: break
                if (p.recipe !== base || changes[id].orEmpty().size != todo.size) continue
                AppState.upsert(n.applyTo(p))
                _notes.value += id to "AutoEQ: 오차 %.2f → %.2f dB · 필터 %d개".format(res.errorBefore, res.errorAfter, res.filters.size)
                break
            }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            _notes.value += id to "⚠ 맞추지 못했어요: ${e.message}"
        } finally {
            changes -= id
            _want.value -= id
        }
    }
}
