package com.rescuecircle.routing

import com.google.gson.annotations.SerializedName
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

/**
 * Retrofit interface + wire models for the OpenRouteService directions API.
 * Docs: https://openrouteservice.org/dev/#/api-docs
 *
 * An interface (rather than a hard-wired client) so OrsRouteProvider's request building and
 * response parsing can be unit-tested against a fake, with no network.
 */
interface OrsApi {
    @POST("v2/directions/driving-car/geojson")
    suspend fun getRoute(
        @Header("Authorization") apiKey: String,
        @Body body: OrsRouteRequest
    ): OrsDirectionsResponse
}

data class OrsRouteOptions(
    @SerializedName("target_count") val targetCount: Int = 2,
    @SerializedName("weight_factor") val weightFactor: Double = 1.6
)

data class OrsRouteRequest(
    /** [[lon, lat], …] — note ORS wants longitude first. */
    val coordinates: List<List<Double>>,
    val instructions: Boolean = false,
    val units: String = "m",
    // -1 = unlimited snap radius; without this ORS returns error 2010
    // ("could not find routable point") whenever A or B is far from a mapped road.
    val radiuses: List<Double> = listOf(-1.0, -1.0),
    @SerializedName("alternative_routes") val alternativeRoutes: OrsRouteOptions? = null
)

data class OrsSummary(
    val distance: Double?,
    val duration: Double?
)

data class OrsDirectionsResponse(
    val features: List<OrsFeature>?
)

data class OrsFeature(
    val geometry: OrsGeometry?,
    val properties: OrsProperties?
)

data class OrsGeometry(
    val coordinates: List<List<Double>>?           // [[lon,lat], …]
)

data class OrsProperties(
    val summary: OrsSummary?,
    val segments: List<OrsSegment>?
)

data class OrsSegment(
    val distance: Double?,
    val duration: Double?,
    val steps: List<OrsStep>?
)

data class OrsStep(
    val instruction: String?,
    val distance: Double?,
    val duration: Double?
)
