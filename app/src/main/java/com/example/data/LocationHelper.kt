package com.example.data

import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val TAG = "LocationHelper"

data class GeoPoint(
    val lat: Double,
    val lng: Double,
    val resolvedAddress: String? = null
)

object LocationHelper {

    suspend fun geocodeAddress(context: Context, query: String): GeoPoint? = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || !Geocoder.isPresent()) return@withContext null
        try {
            val geocoder = Geocoder(context.applicationContext, Locale.getDefault())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocationName(trimmed, 1) { results ->
                        val addr = results.firstOrNull()
                        if (addr != null) {
                            val label = listOfNotNull(
                                addr.featureName,
                                addr.subLocality,
                                addr.locality,
                                addr.countryName
                            ).distinct().joinToString(", ").ifBlank { trimmed }
                            cont.resume(GeoPoint(addr.latitude, addr.longitude, label))
                        } else {
                            cont.resume(null)
                        }
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                val addr = geocoder.getFromLocationName(trimmed, 1)?.firstOrNull()
                if (addr != null) {
                    val label = listOfNotNull(
                        addr.featureName,
                        addr.subLocality,
                        addr.locality,
                        addr.countryName
                    ).distinct().joinToString(", ").ifBlank { trimmed }
                    GeoPoint(addr.latitude, addr.longitude, label)
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Geocoding failed for '$trimmed': ${e.message}")
            null
        }
    }

    suspend fun reverseGeocode(context: Context, lat: Double, lng: Double): String? = withContext(Dispatchers.IO) {
        if (!Geocoder.isPresent()) return@withContext null
        try {
            val geocoder = Geocoder(context.applicationContext, Locale.getDefault())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocation(lat, lng, 1) { results ->
                        val addr = results.firstOrNull()
                        val text = addr?.getAddressLine(0)
                        cont.resume(text)
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                val addr = geocoder.getFromLocation(lat, lng, 1)?.firstOrNull()
                addr?.getAddressLine(0)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Reverse geocoding failed: ${e.message}")
            null
        }
    }

    fun getLastKnownDeviceLocation(context: Context): GeoPoint? {
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = buildList {
            if (hasFine) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        var best: Location? = null
        for (provider in providers) {
            try {
                val loc = lm.getLastKnownLocation(provider) ?: continue
                if (best == null || loc.accuracy < best.accuracy) {
                    best = loc
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "Location permission revoked for $provider")
            }
        }
        return best?.let { GeoPoint(it.latitude, it.longitude) }
    }

    fun distanceKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        if ((lat1 == 0.0 && lng1 == 0.0) || (lat2 == 0.0 && lng2 == 0.0)) return -1.0
        val earthRadiusKm = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2) * sin(dLng / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return Math.round(earthRadiusKm * c * 10.0) / 10.0
    }

    fun openInGoogleMaps(context: Context, locationText: String, lat: Double = 0.0, lng: Double = 0.0) {
        val uri = if (lat != 0.0 || lng != 0.0) {
            Uri.parse("geo:$lat,$lng?q=$lat,$lng(${Uri.encode(locationText.ifBlank { "Tuition Location" })})")
        } else {
            Uri.parse("geo:0,0?q=${Uri.encode(locationText)}")
        }
        val mapsIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.google.android.apps.maps")
        }
        try {
            context.startActivity(mapsIntent)
        } catch (_: Exception) {
            val webUrl = if (lat != 0.0 || lng != 0.0) {
                "https://www.google.com/maps/search/?api=1&query=$lat,$lng"
            } else {
                "https://www.google.com/maps/search/?api=1&query=${Uri.encode(locationText)}"
            }
            openExternalUrl(context, webUrl)
        }
    }

    fun openDirections(
        context: Context,
        homeLat: Double,
        homeLng: Double,
        homeAddress: String,
        jobLat: Double,
        jobLng: Double,
        jobAddress: String
    ) {
        val origin = if (homeLat != 0.0 || homeLng != 0.0) "$homeLat,$homeLng" else Uri.encode(homeAddress)
        val destination = if (jobLat != 0.0 || jobLng != 0.0) "$jobLat,$jobLng" else Uri.encode(jobAddress)
        val url = if (origin.isNotBlank()) {
            "https://www.google.com/maps/dir/?api=1&origin=$origin&destination=$destination"
        } else {
            "https://www.google.com/maps/search/?api=1&query=$destination"
        }
        openExternalUrl(context, url)
    }

    fun openExternalUrl(context: Context, url: String) {
        if (url.isBlank()) return
        val normalized = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized))
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to open URL $normalized: ${e.message}")
        }
    }

    fun openAppOrUrl(context: Context, packageName: String, url: String) {
        if (packageName.isNotBlank()) {
            val launch = context.packageManager.getLaunchIntentForPackage(packageName)
            if (launch != null) {
                try {
                    context.startActivity(launch)
                    return
                } catch (_: Exception) {
                    // Fall back to URL below
                }
            }
        }
        openExternalUrl(context, url)
    }

    fun dialPhone(context: Context, phone: String) {
        val clean = phone.filter { it.isDigit() || it == '+' }
        if (clean.isEmpty()) return
        try {
            context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean")))
        } catch (e: Exception) {
            Log.w(TAG, "Cannot dial $clean: ${e.message}")
        }
    }

    fun openWhatsApp(context: Context, phone: String, message: String) {
        val digits = phone.filter { it.isDigit() }
        if (digits.isEmpty()) return
        val url = "https://wa.me/$digits?text=${Uri.encode(message)}"
        openExternalUrl(context, url)
    }
}
