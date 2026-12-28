package com.ifyou.axonory

import android.app.Application
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.ifyou.axonory.di.AppGraph
import com.ifyou.axonory.texts.AxonoryTexts
import dev.zacsweers.metro.createGraphFactory
import java.util.Locale

internal object AppLocale {
    var version by mutableIntStateOf(0)
        internal set
}

class AxonoryApplication : Application() {
    internal val appGraph: AppGraph by lazy {
        createGraphFactory<AppGraph.Factory>().create(this)
    }

    override fun onCreate() {
        super.onCreate()
        syncLocale(resources.configuration)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncLocale(newConfig)
    }

    private fun syncLocale(configuration: Configuration) {
        val locale = configuration.locales.get(0) ?: Locale.getDefault()
        AxonoryTexts.useLanguage(locale.language)
        AppLocale.version++
    }
}
