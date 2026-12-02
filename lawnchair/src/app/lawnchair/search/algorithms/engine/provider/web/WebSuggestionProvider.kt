package app.lawnchair.search.algorithms.engine.provider.web

import android.content.Context
import android.util.Log
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.search.algorithms.engine.SearchProvider
import app.lawnchair.search.algorithms.engine.SearchResult
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.timeout

object WebSuggestionProvider : SearchProvider {
    override val id = "web_suggestions"

    override fun search(
        context: Context,
        query: String,
    ): Flow<List<SearchResult>> {
        val prefs = PreferenceManager.getInstance(context)
        val prefs2 = PreferenceManager2.getInstance(context)

        if (query.isBlank() || !prefs.searchResultStartPageSuggestion.get()) {
            return flow { emit(emptyList()) }
        }

        val provider = prefs2.webSuggestionProvider.firstCached()
        val timeout = prefs2.maxWebSuggestionDelay.firstCached()
        val maxResults = prefs2.maxWebSuggestionResultCount.firstCached()

        val webProvider = provider
            .configure(context)

        return flow {
            delay(DEBOUNCE_DELAY_MS)
            emitAll(
                webProvider.getSuggestions(query)
                    .timeout(timeout.milliseconds),
            )
        }
            .catch { error ->
                if (error is TimeoutCancellationException) {
                    Log.w(TAG, "Web suggestion request timed out")
                    emit(emptyList())
                } else if (error is CancellationException) {
                    throw error
                } else {
                    Log.w(TAG, "Web suggestion request failed", error)
                    emit(emptyList())
                }
            }
            .map { suggestions ->
                suggestions
                    .take(maxResults)
                    .map { suggestion ->
                        SearchResult.WebSuggestion(suggestion = suggestion, provider = webProvider.id)
                    }
            }
    }

    private const val DEBOUNCE_DELAY_MS = 200L
    const val TAG: String = "WebSuggestionProvider"
}
