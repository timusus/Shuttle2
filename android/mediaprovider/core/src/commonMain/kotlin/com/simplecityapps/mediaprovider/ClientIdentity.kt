package com.simplecityapps.mediaprovider

import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import kotlin.uuid.Uuid

/** Stable per install, so a server's device list doesn't gain an entry every launch. */
class ClientIdentity(
    idSource: () -> String,
    val clientName: String,
    val version: String,
    val deviceName: String
) {
    constructor(id: String, clientName: String, version: String, deviceName: String) : this({ id }, clientName, version, deviceName)

    // Read on first use (a request header, off main), not at construction: the first secure-store open is slow
    val id: String by lazy(idSource)
}

/** Generates a UUID on first call and persists it, so later calls against the same store return the same id. */
fun SecurePreferenceManager.getOrCreateClientId(): String = clientId ?: Uuid.random().toString().also { clientId = it }
