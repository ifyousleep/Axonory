package com.ifyou.axonory.di

import android.content.Context
import androidx.lifecycle.ViewModel
import com.ifyou.axonory.AppStringResolver
import com.ifyou.axonory.ResourceAppStrings
import com.ifyou.axonory.Stage1StateStore
import com.ifyou.axonory.files.AndroidStage1StateStore
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.files.DataStoreVaultPreferences
import com.ifyou.axonory.files.DriveAuth
import com.ifyou.axonory.files.VaultPreferences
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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.reflect.KClass

abstract class AppScope private constructor()

@Qualifier
annotation class WriterDispatcher

@Qualifier
annotation class WriterScope

@Qualifier
annotation class AppCoroutineScope

@Qualifier
annotation class VaultPrefsScope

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
    @AppCoroutineScope
    fun provideAppCoroutineScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Provides
    @SingleIn(AppScope::class)
    @VaultPrefsScope
    fun provideVaultPrefsScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    @Provides
    @SingleIn(AppScope::class)
    fun provideVaultPreferences(appContext: Context, @VaultPrefsScope scope: CoroutineScope): VaultPreferences =
        DataStoreVaultPreferences(appContext, scope)

    @Provides
    @SingleIn(AppScope::class)
    fun provideVaults(appContext: Context, prefs: VaultPreferences, strings: AppStringResolver): Vaults =
        Vaults.create(appContext, prefs, strings)

    @Provides
    @SingleIn(AppScope::class)
    fun provideAppearancePreferences(appContext: Context, @AppCoroutineScope scope: CoroutineScope): AppearancePreferences =
        AppearancePreferences(appContext, scope)

    @Provides
    @SingleIn(AppScope::class)
    fun provideDriveAuth(appContext: Context): DriveAuth = DriveAuth(appContext)

    @Provides
    @SingleIn(AppScope::class)
    fun provideStage1StateStore(appContext: Context): Stage1StateStore = AndroidStage1StateStore(appContext)

    @Provides
    @WriterDispatcher
    fun provideWriterDispatcher(): CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    @Provides
    @SingleIn(AppScope::class)
    @WriterScope
    fun provideWriterScope(@WriterDispatcher dispatcher: CoroutineDispatcher): CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher)

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Provides appContext: Context): AppGraph
    }
}
