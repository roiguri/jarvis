package com.jarvis.app

import android.content.Context
import com.jarvis.app.data.connect.HealthApi
import com.jarvis.app.data.connect.HealthApiImpl
import com.jarvis.app.data.network.AndroidConnectivity
import com.jarvis.app.data.network.Connectivity
import com.jarvis.app.data.network.HttpClientFactory
import com.jarvis.app.data.network.JsonHttp

/**
 * The dependency graph, hand-rolled. Small and flat enough that a `by lazy` bag
 * beats Hilt — every consumer takes its dependencies by constructor, so tests
 * build them directly with fakes. It grows one binding at a time as slices land.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    private val httpClient by lazy { HttpClientFactory.create() }
    private val connectivity: Connectivity by lazy { AndroidConnectivity(appContext) }
    private val jsonHttp by lazy { JsonHttp(httpClient, connectivity) }

    val healthApi: HealthApi by lazy { HealthApiImpl(jsonHttp) }
}
