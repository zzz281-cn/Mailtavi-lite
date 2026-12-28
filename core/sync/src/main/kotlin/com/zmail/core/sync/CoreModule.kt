package com.zmail.core.sync

import android.content.Context
import com.zmail.core.backup.WebDavClient
import com.zmail.core.graph.OutlookGraphClient
import com.zmail.core.graph.OutlookOAuthClient
import com.zmail.core.imap.ImapMailBackend
import com.zmail.core.model.MailBackend
import com.zmail.core.network.BucketedRateLimiter
import com.zmail.core.network.RoutedSocketFactory
import com.zmail.core.security.BodyTokenStore
import com.zmail.core.security.CredentialVault
import com.zmail.core.security.TinkCredentialVault
import com.zmail.core.sync.translation.AiTranslationTransport
import com.zmail.core.sync.translation.LanguageDetector
import com.zmail.core.sync.translation.MlKitLanguageDetector
import com.zmail.core.sync.translation.MlKitModelPackManager
import com.zmail.core.sync.translation.MlKitOfflineTranslator
import com.zmail.core.sync.translation.ModelPackManager
import com.zmail.core.sync.translation.OfflineTranslator
import com.zmail.core.sync.translation.OkHttpAiTranslationTransport
import com.zmail.core.sync.translation.OpenAiCompatibleClient
import com.zmail.core.sync.translation.TranslationApiKeyStore
import com.zmail.core.sync.translation.TranslationCache
import com.zmail.core.sync.translation.TranslationCoordinator
import com.zmail.core.smtp.SmtpClient
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.ZmailDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object CoreModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ZmailDatabase =
        ZmailDatabase.create(context)

    @Provides
    @Singleton
    fun provideCredentialVault(@ApplicationContext context: Context): CredentialVault =
        TinkCredentialVault(context)

    @Provides
    @Singleton
    fun provideSecretRepository(
        database: ZmailDatabase,
        vault: CredentialVault
    ): SecretRepository = SecretRepository(database.accountSecretDao(), vault)

    @Provides
    @Singleton
    fun provideBlobStore(@ApplicationContext context: Context): BlobStore =
        BlobStore(BlobStore.directory(context.filesDir))

    @Provides
    @Singleton
    fun provideAppPreferences(@ApplicationContext context: Context): AppPreferences =
        AppPreferences(context)

    @Provides
    @Singleton
    fun provideBodyTokenStore(): BodyTokenStore = BodyTokenStore(maxEntries = 64)

    @Provides
    @Singleton
    fun provideRoutedSocketFactory(): RoutedSocketFactory = RoutedSocketFactory()

    @Provides
    @Singleton
    fun provideBucketedRateLimiter(): BucketedRateLimiter = BucketedRateLimiter()

    @Provides
    @Singleton
    fun provideImapMailBackend(
        socketFactory: RoutedSocketFactory,
        rateLimiter: BucketedRateLimiter
    ): ImapMailBackend = ImapMailBackend(socketFactory, rateLimiter)

    @Provides
    @Singleton
    fun provideSmtpClient(
        socketFactory: RoutedSocketFactory,
        rateLimiter: BucketedRateLimiter
    ): SmtpClient = SmtpClient(socketFactory, rateLimiter)

    @Provides
    @Singleton
    fun provideOutlookOAuthClient(
        socketFactory: RoutedSocketFactory,
        rateLimiter: BucketedRateLimiter
    ): OutlookOAuthClient = OutlookOAuthClient(socketFactory, rateLimiter = rateLimiter)

    @Provides
    @Singleton
    fun provideOutlookGraphClient(
        socketFactory: RoutedSocketFactory,
        rateLimiter: BucketedRateLimiter
    ): OutlookGraphClient = OutlookGraphClient(socketFactory, rateLimiter)

    @Provides
    @Singleton
    fun provideWebDavClient(
        socketFactory: RoutedSocketFactory
    ): WebDavClient = WebDavClient(socketFactory)

    @Provides
    @Singleton
    fun provideMailBackend(hybridMailBackend: HybridMailBackend): MailBackend = hybridMailBackend

    @Provides
    @Singleton
    fun provideTranslationCache(): TranslationCache = TranslationCache()

    @Provides
    @Singleton
    fun provideTranslationApiKeyStore(vault: CredentialVault): TranslationApiKeyStore =
        TranslationApiKeyStore(vault)

    @Provides
    @Singleton
    fun provideLanguageDetector(): LanguageDetector = MlKitLanguageDetector()

    @Provides
    @Singleton
    fun provideModelPackManager(): ModelPackManager = MlKitModelPackManager()

    @Provides
    @Singleton
    fun provideOfflineTranslator(packManager: ModelPackManager): OfflineTranslator =
        MlKitOfflineTranslator(packManager)

    @Provides
    @Singleton
    fun provideAiTranslationTransport(): AiTranslationTransport = OkHttpAiTranslationTransport()

    @Provides
    @Singleton
    fun provideOpenAiCompatibleClient(transport: AiTranslationTransport): OpenAiCompatibleClient =
        OpenAiCompatibleClient(transport)

    @Provides
    @Singleton
    fun provideTranslationCoordinator(
        preferences: AppPreferences,
        languageDetector: LanguageDetector,
        modelPackManager: ModelPackManager,
        offlineTranslator: OfflineTranslator,
        aiClient: OpenAiCompatibleClient,
        apiKeyStore: TranslationApiKeyStore,
        cache: TranslationCache
    ): TranslationCoordinator = TranslationCoordinator(
        preferences = preferences,
        languageDetector = languageDetector,
        modelPackManager = modelPackManager,
        offlineTranslator = offlineTranslator,
        aiClient = aiClient,
        apiKeyStore = apiKeyStore,
        cache = cache
    )
}
