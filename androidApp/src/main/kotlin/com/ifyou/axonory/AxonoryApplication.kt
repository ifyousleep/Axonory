package com.ifyou.axonory

import android.app.Application
import com.ifyou.axonory.di.AppGraph
import dev.zacsweers.metro.createGraphFactory

class AxonoryApplication : Application() {
    internal val appGraph: AppGraph by lazy {
        createGraphFactory<AppGraph.Factory>().create(this)
    }
}
