package com.organizer.data

import io.ktor.client.HttpClient

/** HTTP client with the platform's engine (OkHttp on Android, Java on desktop, Darwin on iOS). HTTPS only. */
expect fun createHttpClient(): HttpClient
