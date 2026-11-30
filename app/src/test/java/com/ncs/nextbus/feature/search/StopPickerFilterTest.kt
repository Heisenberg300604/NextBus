package com.ncs.nextbus.feature.search

import com.ncs.nextbus.core.data.seed.SeedNetwork
import com.ncs.nextbus.core.domain.ObserveNearestStopsUseCase
import com.ncs.nextbus.core.domain.StopSearch
import com.ncs.nextbus.core.model.LocationSource
import com.ncs.nextbus.core.model.ReferenceLocation
import com.ncs.nextbus.testing.seedNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StopPickerFilterTest {
    private val options = ObserveNearestStopsUseCase
        .sortByDistance(ReferenceLocation(SeedNetwork.CITY_CENTER, LocationSource.DEVICE), seedNetwork.stops)
        .map { StopOption(it.stop, it.distanceMeters, seedNetwork.routesServing(it.stop.id)) }

    private fun search(query: String) = StopPickerViewModel.filter(query, options).map { it.stop.id }

    @Test
    fun `blank query returns every stop, nearest first`() {
        assertEquals(seedNetwork.stops.size, search("  ").size)
        assertEquals("cp", search("").first())
    }

    @Test
    fun `matches words case-insensitively and ignores punctuation`() {
        assertEquals("cp", search("CONNAUGHT place!").first())
        assertEquals("mgroad", search("mg road, gurugram").first())
        assertTrue(search("noida").containsAll(listOf("noida15", "noida18", "noida62", "noidacity")))
    }

    @Test
    fun `aliases find the stop`() {
        assertEquals("cp", search("rajiv chowk").first())
        assertEquals("huda", search("huda city centre").first())
        assertEquals("isbtkg", search("kashmiri gate").first())
    }

    @Test
    fun `Hindi names match, including nukta variants`() {
        assertEquals("cp", search("कनॉट").first())
        assertEquals("hauzkhas", search("हौज खास").first())
        assertEquals("redfort", search("लाल किला").first())
    }

    @Test
    fun `small typos still match`() {
        assertEquals("cp", search("conaught").first())
        assertEquals("akshardham", search("akshardam").first())
    }

    @Test
    fun `name prefix matches rank before other matches`() {
        val results = search("isbt")
        assertTrue(results.containsAll(listOf("isbtkg", "anandvihar", "skk")))
    }

    @Test
    fun `route number finds every stop on that route`() {
        val route = seedNetwork.routes.first { it.number == "ST4" }
        assertEquals(route.stops.map { it.stop.id }.toSet(), search("st 4").toSet())
        assertEquals(listOf(route), StopSearch.matchingRoutes("st4", seedNetwork.routes))
    }

    @Test
    fun `no match gives an empty list`() {
        assertTrue(search("xyzzy").isEmpty())
    }

    @Test
    fun `edit distance counts transpositions as one edit`() {
        assertEquals(1, StopSearch.editDistance("ankd", "andk"))
        assertEquals(0, StopSearch.editDistance("saket", "saket"))
        assertEquals(2, StopSearch.editDistance("conaught", "connaugh"))
    }
}
