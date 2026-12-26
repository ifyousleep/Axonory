package com.ifyou.axonory.di

import android.content.Context
import androidx.lifecycle.ViewModel
import com.ifyou.axonory.AppStringResolver
import com.ifyou.axonory.ResourceAppStrings
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.files.Vaults
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.MetroViewModelFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelGraph
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

abstract class AppScope private constructor()

@Qualifier
annotation class WriterDispatcher

@Qualifier
annotation class WriterScope

@Inject
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
class AppViewModelFactory(
    override val viewModelProviders: Map<KClass<out ViewModel>, () -> ViewModel>,
    override val assistedFactoryProviders: Map<KClass<out ViewModel>, () -> ViewModelAssistedFactory>,
    override val manualAssistedFactoryProviders: Map<KClass<out ManualViewModelAssistedFactory>, () -> ManualViewModelAssistedFactory>,
) : MetroViewModelFactory()

@SingleIn(AppScope::class)
@DependencyGraph(AppScope::class)
internal interface AppGraph : ViewModelGraph {
    val viewModelFactory: MetroViewModelFactory

    @Provides
    @SingleIn(AppScope::class)
    fun provideStrings(appContext: Context): AppStringResolver = ResourceAppStrings(appContext)

    @Provides
    @SingleIn(AppScope::class)
    fun provideVaults(appContext: Context, strings: AppStringResolver): Vaults = Vaults.create(appContext, strings)

    @Provides
    @SingleIn(AppScope::class)
    fun provideAppearancePreferences(appContext: Context): AppearancePreferences = AppearancePreferences(appContext)

    @Provides
    @SingleIn(AppScope::class)
    @WriterDispatcher
    fun provideWriterDispatcher(): CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    @Provides
    @SingleIn(AppScope::class)
    @WriterScope
    fun provideWriterScope(@WriterDispatcher dispatcher: CoroutineDispatcher): CoroutineScope =
        CoroutineScope(SupervisorJob() + dispatcher)

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Provides appContext: Context): AppGraph
    }
}
