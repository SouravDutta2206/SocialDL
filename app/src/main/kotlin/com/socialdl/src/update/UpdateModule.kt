package com.socialdl.src.update

import android.content.Context
import com.socialdl.src.core.database.dao.DownloadJobDao
import com.socialdl.src.core.python.updater.ActiveDownloadsGuard
import com.socialdl.src.core.python.updater.LibraryUpdateWorkScheduler
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object UpdateModule {

    @Provides
    @Singleton
    fun provideActiveDownloadsGuard(
        downloadJobDao: DownloadJobDao,
    ): ActiveDownloadsGuard = ActiveDownloadsGuard {
        downloadJobDao.getActiveJobs().isNotEmpty()
    }

    @Provides
    @Singleton
    fun provideLibraryUpdateWorkScheduler(
        @ApplicationContext context: Context,
    ): LibraryUpdateWorkScheduler = LibraryUpdateWorkScheduler { enabled ->
        LibraryUpdateWorker.sync(context, enabled)
    }
}
