package tw.com.investlife.di

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import tw.com.investlife.data.ai.LiteRtLmEngine
import tw.com.investlife.data.ai.OnDeviceLlmLifecycleManager
import tw.com.investlife.domain.ai.OnDeviceLlmEngine
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AiModule {

    @Binds
    @Singleton
    abstract fun bindOnDeviceLlmEngine(
        impl: LiteRtLmEngine,
    ): OnDeviceLlmEngine

    companion object {
        @Provides
        @Singleton
        fun provideOnDeviceLlmLifecycleManager(
            engine: OnDeviceLlmEngine,
        ): OnDeviceLlmLifecycleManager = OnDeviceLlmLifecycleManager(
            engine = engine,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
    }
}
