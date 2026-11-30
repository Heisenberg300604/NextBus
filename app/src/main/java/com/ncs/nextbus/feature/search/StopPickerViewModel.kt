package com.ncs.nextbus.feature.search

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ncs.nextbus.core.data.repository.TransitRepository
import com.ncs.nextbus.core.domain.ObserveNearestStopsUseCase
import com.ncs.nextbus.core.domain.ObserveReferenceLocationUseCase
import com.ncs.nextbus.core.domain.StopSearch
import com.ncs.nextbus.core.model.Route
import com.ncs.nextbus.core.model.Stop
import com.ncs.nextbus.navigation.StopField
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class StopOption(val stop: Stop, val distanceMeters: Double, val routes: List<Route>)

sealed interface StopPickerUiState {
    data object Loading : StopPickerUiState
    data object Error : StopPickerUiState
    data class Success(
        val query: String,
        /** Shown above the results when the query is empty and the device location is known. */
        val nearest: StopOption?,
        val results: List<StopOption>,
        /** Routes whose number or name matches the query, so passengers can open a route directly. */
        val matchingRoutes: List<Route> = emptyList(),
    ) : StopPickerUiState
}

@HiltViewModel
class StopPickerViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    transitRepository: TransitRepository,
    observeReferenceLocation: ObserveReferenceLocationUseCase,
) : ViewModel() {
    val field: StopField = savedStateHandle.get<String>("field")
        ?.let { runCatching { StopField.valueOf(it) }.getOrNull() }
        ?: StopField.FROM

    private val query = savedStateHandle.getStateFlow(KEY_QUERY, "")

    val uiState: StateFlow<StopPickerUiState> = combine(
        transitRepository.observeNetwork(),
        observeReferenceLocation(),
        query,
    ) { network, reference, q ->
        val options = ObserveNearestStopsUseCase.sortByDistance(reference, network.stops).map {
            StopOption(it.stop, it.distanceMeters, network.routesServing(it.stop.id))
        }
        StopPickerUiState.Success(
            query = q,
            nearest = if (q.isBlank() && reference.isDevice) options.firstOrNull() else null,
            results = filter(q, options),
            matchingRoutes = StopSearch.matchingRoutes(q, network.routes),
        ) as StopPickerUiState
    }
        .catch { emit(StopPickerUiState.Error) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StopPickerUiState.Loading)

    fun onQueryChange(value: String) {
        savedStateHandle[KEY_QUERY] = value.take(MAX_QUERY_LENGTH)
    }

    companion object {
        const val KEY_QUERY = "query"
        const val MAX_QUERY_LENGTH = 60

        /** Fuzzy, bilingual match (see [StopSearch]); best matches first, then nearer stops. */
        fun filter(query: String, options: List<StopOption>): List<StopOption> {
            if (StopSearch.normalize(query).isEmpty()) return options
            return options
                .mapNotNull { option -> StopSearch.score(query, option.stop, option.routes)?.let { option to it } }
                .sortedWith(compareBy({ it.second }, { it.first.distanceMeters }))
                .map { it.first }
        }
    }
}
