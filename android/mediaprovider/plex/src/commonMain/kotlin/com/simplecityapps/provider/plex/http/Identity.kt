package com.simplecityapps.provider.plex.http

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A Plex Media Server's `/identity`. */
@Serializable
data class IdentityResult(
    @SerialName("MediaContainer") val mediaContainer: IdentityContainer
)

@Serializable
data class IdentityContainer(
    val machineIdentifier: String? = null
)
