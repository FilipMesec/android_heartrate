package hr.heartrate.ppg

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

enum class MeasureMode { TIMED, CONTINUOUS }

/**
 * Korisničke postavke, spremljene lokalno u SharedPreferences.
 * Vrijednosti su Compose stanje, pa se UI sam osvježi kad se promijene.
 * Nova opcija = novo polje + ključ ovdje + redak u SettingsScreen.
 */
class AppSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("puls_settings", Context.MODE_PRIVATE)

    var durationS by mutableIntStateOf(
        prefs.getInt(KEY_DURATION, DEFAULT_DURATION_S).coerceIn(MIN_DURATION_S, MAX_DURATION_S)
    )
        private set

    var mode by mutableStateOf(
        runCatching { MeasureMode.valueOf(prefs.getString(KEY_MODE, null) ?: "") }
            .getOrDefault(MeasureMode.TIMED)
    )
        private set

    var showGraph by mutableStateOf(prefs.getBoolean(KEY_SHOW_GRAPH, false))
        private set

    fun updateDuration(seconds: Int) {
        durationS = seconds.coerceIn(MIN_DURATION_S, MAX_DURATION_S)
        prefs.edit { putInt(KEY_DURATION, durationS) }
    }

    fun updateMode(m: MeasureMode) {
        mode = m
        prefs.edit { putString(KEY_MODE, m.name) }
    }

    fun updateShowGraph(show: Boolean) {
        showGraph = show
        prefs.edit { putBoolean(KEY_SHOW_GRAPH, show) }
    }

    fun resetToDefaults() {
        updateDuration(DEFAULT_DURATION_S)
        updateShowGraph(false)
    }

    companion object {
        const val DEFAULT_DURATION_S = 12
        const val MIN_DURATION_S = 5
        const val MAX_DURATION_S = 60
        private const val KEY_DURATION = "duration_s"
        private const val KEY_MODE = "mode"
        private const val KEY_SHOW_GRAPH = "show_graph"
    }
}
