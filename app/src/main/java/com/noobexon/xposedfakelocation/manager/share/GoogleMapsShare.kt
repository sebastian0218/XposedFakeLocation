package com.noobexon.xposedfakelocation.manager.share

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import com.noobexon.xposedfakelocation.manager.geo.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Places shared into the app (e.g. from Google Maps), waiting for the map screen to pick them up.
 * Added by 馬駿逸 & Claude.
 */
object SharedPlaceInbox {
    private val _place = MutableStateFlow<Place?>(null)
    val place: StateFlow<Place?> = _place.asStateFlow()

    fun post(place: Place) { _place.value = place }
    fun consume(): Place? = _place.value.also { _place.value = null }
}

/** Why a shared text could not be turned into a place. */
enum class ShareFailure { NO_LINK, NETWORK, NOT_FOUND }

class ShareResolveException(val failure: ShareFailure, cause: Throwable? = null) : Exception(failure.name, cause)

/**
 * Turns the text Google Maps shares ("name\nhttps://maps.app.goo.gl/...") into a [Place].
 *
 * 1. Expand the short link by following its redirects (no page download).
 * 2. Dropped pins carry coordinates in the expanded URL (!3d..!4d.., /place/lat,lng, @lat,lng, q=lat,lng).
 * 3. Businesses only carry their address/name in /place/<text>; those go through Android's [Geocoder].
 */
object GoogleMapsShareResolver {
    private val urlRegex = Regex("""https?://\S+""")
    private val pinRegex = Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)""")
    private val placeCoordRegex = Regex("""/place/(-?\d+(?:\.\d+)?),\s*(-?\d+(?:\.\d+)?)(?:[/?]|$)""")
    private val atRegex = Regex("""@(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)""")
    private val queryCoordRegex = Regex("""[?&](?:q|ll|query|center|destination)=(-?\d+(?:\.\d+)?)(?:,|%2C)\s*(-?\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
    private val placeTextRegex = Regex("""/place/([^/?]+)""")
    private const val MAX_REDIRECTS = 8
    private const val TIMEOUT_MS = 10_000

    suspend fun resolve(context: Context, sharedText: String): Place {
        val link = urlRegex.find(sharedText)?.value ?: throw ShareResolveException(ShareFailure.NO_LINK)
        val title = sharedText.substringBefore(link).trim().lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()

        val expanded = expand(link)
        val decoded = runCatching { URLDecoder.decode(expanded, "UTF-8") }.getOrDefault(expanded)

        coordinatesIn(decoded)?.let { (lat, lng) ->
            return Place(title = title.ifEmpty { "%.6f, %.6f".format(Locale.US, lat, lng) }, subtitle = "Google Maps", latitude = lat, longitude = lng)
        }

        val placeText = placeTextRegex.find(decoded)?.groupValues?.get(1)?.replace('+', ' ')?.trim().orEmpty()
        val queries = buildList {
            if (placeText.isNotEmpty()) add(placeText)
            if (title.isNotEmpty() && placeText.endsWith(title)) add(placeText.removeSuffix(title).trim())
            if (title.isNotEmpty()) add(title)
        }.filter { it.isNotBlank() }.distinct()
        if (queries.isEmpty()) throw ShareResolveException(ShareFailure.NOT_FOUND)

        for (q in queries) {
            val address = geocode(context, q) ?: continue
            return Place(
                title = title.ifEmpty { q },
                subtitle = address.getAddressLine(0) ?: q,
                latitude = address.latitude,
                longitude = address.longitude,
            )
        }
        throw ShareResolveException(ShareFailure.NOT_FOUND)
    }

    /** Pulls the most precise coordinate pair out of a decoded Google Maps URL. */
    fun coordinatesIn(url: String): Pair<Double, Double>? {
        for (regex in listOf(pinRegex, placeCoordRegex, queryCoordRegex, atRegex)) {
            val m = regex.find(url) ?: continue
            val lat = m.groupValues[1].toDoubleOrNull() ?: continue
            val lng = m.groupValues[2].toDoubleOrNull() ?: continue
            if (lat in -90.0..90.0 && lng in -180.0..180.0) return lat to lng
        }
        return null
    }

    /** Follows HTTP redirects by hand and returns the final URL; only response headers are read. */
    private suspend fun expand(link: String): String = withContext(Dispatchers.IO) {
        var current = link
        try {
            repeat(MAX_REDIRECTS) {
                if (coordinatesIn(current) != null && !current.contains("goo.gl")) return@withContext current
                val conn = URL(current).openConnection() as HttpURLConnection
                try {
                    conn.instanceFollowRedirects = false
                    conn.requestMethod = "HEAD"
                    conn.connectTimeout = TIMEOUT_MS
                    conn.readTimeout = TIMEOUT_MS
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15)")
                    val code = conn.responseCode
                    val location = conn.getHeaderField("Location")
                    if (code in 300..399 && location != null) {
                        current = URL(URL(current), location).toString()
                    } else {
                        return@withContext current
                    }
                } finally {
                    conn.disconnect()
                }
            }
            current
        } catch (e: Exception) {
            if (current != link) current else throw ShareResolveException(ShareFailure.NETWORK, e)
        }
    }

    private suspend fun geocode(context: Context, query: String): Address? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.TAIWAN)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocationName(query, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) {
                            if (cont.isActive) cont.resume(addresses.firstOrNull())
                        }
                        override fun onError(errorMessage: String?) {
                            if (cont.isActive) cont.resume(null)
                        }
                    })
                }
            } else {
                withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocationName(query, 1)?.firstOrNull()
                }
            }
        } catch (e: Exception) {
            null
        }
    }
}
