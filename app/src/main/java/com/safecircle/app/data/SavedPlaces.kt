package com.safecircle.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Place(val id: String, val name: String, val lat: Double, val lng: Double)

/**
 * The user's own places ("Home", "Hostel", "College") for one-tap journeys.
 * Stored only on this phone (SharedPreferences as JSON): where you live never leaves the device
 * until you actually start a journey there.
 */
class SavedPlaces(context: Context) {
    private val prefs = context.getSharedPreferences("safecircle_places", Context.MODE_PRIVATE)

    private val _places = MutableStateFlow(load())
    val places: StateFlow<List<Place>> = _places.asStateFlow()

    fun add(name: String, lat: Double, lng: Double): Place {
        val place = Place(UUID.randomUUID().toString(), name.trim(), lat, lng)
        save(_places.value + place)
        return place
    }

    fun remove(id: String) = save(_places.value.filterNot { it.id == id })

    private fun save(list: List<Place>) {
        val json = JSONArray()
        list.forEach { json.put(JSONObject().put("id", it.id).put("name", it.name).put("lat", it.lat).put("lng", it.lng)) }
        prefs.edit().putString(KEY, json.toString()).apply()
        _places.value = list
    }

    private fun load(): List<Place> = runCatching {
        val json = JSONArray(prefs.getString(KEY, "[]"))
        (0 until json.length()).map { i ->
            val o = json.getJSONObject(i)
            Place(o.getString("id"), o.getString("name"), o.getDouble("lat"), o.getDouble("lng"))
        }
    }.getOrDefault(emptyList())

    private companion object {
        const val KEY = "places"
    }
}
