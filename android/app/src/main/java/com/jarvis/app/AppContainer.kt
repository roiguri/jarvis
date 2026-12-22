package com.jarvis.app

import com.jarvis.app.data.attachments.EditedPhotoRenderer
import com.jarvis.app.data.attachments.PhotoEditRenderer
import com.jarvis.app.data.attachments.VideoMedia
import android.content.Context
import androidx.work.DelegatingWorkerFactory
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import com.jarvis.app.data.actions.ActionsApi
import com.jarvis.app.data.actions.ActionsApiImpl
import com.jarvis.app.data.actions.BlockActionCoordinator
import com.jarvis.app.data.attachments.AttachmentSaver
import com.jarvis.app.data.attachments.mediaStoreWriter
import com.jarvis.app.data.apps.AppOrderStore
import com.jarvis.app.data.apps.AppQueryCache
import com.jarvis.app.data.apps.AppQueryCacheDatabase
import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.AppQueryClientImpl
import com.jarvis.app.data.apps.AppsApi
import com.jarvis.app.data.apps.AppsApiImpl
import com.jarvis.app.data.apps.AppsCache
import com.jarvis.app.data.apps.AppsManifestStore
import com.jarvis.app.data.apps.CollectionLayoutStore
import com.jarvis.app.data.apps.DataStoreAppOrderStore
import com.jarvis.app.data.apps.DataStoreAppsManifestStore
import com.jarvis.app.data.apps.DataStoreCollectionLayoutStore
import com.jarvis.app.data.apps.RoomAppQueryCache
import com.jarvis.app.data.audio.AudioPlaybackController
import com.jarvis.app.data.live.DataStoreLivePreferencesStore
import com.jarvis.app.data.live.LivePreferencesStore
import com.jarvis.app.data.live.LiveSessionController
import com.jarvis.app.data.audio.RecordedAudioCache
import com.jarvis.app.data.auth.AuthApi
import com.jarvis.app.data.auth.AuthApiImpl
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.chat.CommandsApi
import com.jarvis.app.data.chat.CommandsApiImpl
import com.jarvis.app.data.chat.CommandsCache
import com.jarvis.app.data.chat.HistoryApi
import com.jarvis.app.data.chat.HistoryApiImpl
import com.jarvis.app.data.chat.SearchApi
import com.jarvis.app.data.chat.SearchApiImpl
import com.jarvis.app.data.chat.MessagesApi
import com.jarvis.app.data.chat.MessagesApiImpl
import com.jarvis.app.data.composer.ComposerDraft
import com.jarvis.app.data.composer.ComposerRequests
import com.jarvis.app.data.composer.DataStoreDraftStore
import com.jarvis.app.data.composer.ShareIngest
import com.jarvis.app.data.events.ChatEventHandler
import com.jarvis.app.data.events.EventStream
import com.jarvis.app.data.linkpreview.LinkPreviewDatabase
import com.jarvis.app.data.linkpreview.LinkPreviewFetcher
import com.jarvis.app.data.linkpreview.LinkPreviewSource
import com.jarvis.app.data.linkpreview.LinkPreviews
import com.jarvis.app.data.linkpreview.linkPreviewImageLoader
import com.jarvis.app.data.navigation.NavigationIntents
import com.jarvis.app.data.outbox.BlurPreviewEncoder
import com.jarvis.app.data.outbox.MessageSender
import com.jarvis.app.data.outbox.MessageSubmitter
import com.jarvis.app.data.outbox.Outbox
import com.jarvis.app.data.outbox.SendWorkerFactory
import com.jarvis.app.data.outbox.SentFileCache
import com.jarvis.app.data.connect.DataStoreHistoryEpochStore
import com.jarvis.app.data.connect.HealthApi
import com.jarvis.app.data.connect.HealthApiImpl
import com.jarvis.app.data.connect.HistoryEpochStore
import com.jarvis.app.data.push.DataStoreNotifiedCursorStore
import com.jarvis.app.data.push.DataStoreNotificationPermissionStore
import com.jarvis.app.data.push.NotifiedCursorStore
import com.jarvis.app.data.push.NotificationPermissionStore
import com.jarvis.app.data.push.PushApi
import com.jarvis.app.data.push.PushApiImpl
import com.jarvis.app.data.push.PushTokenRegistrar
import com.jarvis.app.data.network.AndroidConnectivity
import com.jarvis.app.data.network.AttachmentFileDownloader
import com.jarvis.app.data.network.AttachmentImageLoaderFactory
import com.jarvis.app.data.network.AttachmentUploadSource
import com.jarvis.app.data.network.Connectivity
import com.jarvis.app.data.network.ContentResolverAttachmentSource
import com.jarvis.app.data.network.HttpClientFactory
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.attachmentAuthedClient
import com.jarvis.app.data.session.ConnectionStore
import com.jarvis.app.data.session.DataStoreConnectionStore
import com.jarvis.app.data.session.KeystoreTokenStore
import com.jarvis.app.data.session.SecureTokenStore
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.SessionRepositoryImpl
import com.jarvis.app.data.signals.AndroidNextAlarmReader
import com.jarvis.app.data.signals.DataStoreNextAlarmPreferenceStore
import com.jarvis.app.data.signals.NextAlarmPreferenceStore
import com.jarvis.app.data.signals.NextAlarmSyncWorkerFactory
import com.jarvis.app.data.signals.NextAlarmSyncer
import com.jarvis.app.data.signals.SignalsApi
import com.jarvis.app.data.signals.SignalsApiImpl
import com.jarvis.app.data.signals.WorkManagerNextAlarmScheduler
import com.jarvis.app.data.theme.DataStoreThemePreferenceStore
import com.jarvis.app.data.theme.ThemePreferenceStore
import com.jarvis.app.messaging.NotificationImageMaterializer
import com.jarvis.app.messaging.Notifier
import com.jarvis.app.messaging.coilImageFetch
import com.jarvis.app.ui.chat.attachments.AttachmentBlurEncoder
import com.jarvis.app.ui.chat.attachments.attachmentFileProviderUri
import com.jarvis.app.ui.chat.attachments.coilCacheReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The dependency graph, hand-rolled. Small and flat enough that a `by lazy` bag
 * beats Hilt — every consumer takes its dependencies by constructor, so tests
 * build them directly with fakes.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    private val httpClient by lazy { HttpClientFactory.create() }
    private val connectivity: Connectivity by lazy { AndroidConnectivity(appContext) }
    private val jsonHttp by lazy { JsonHttp(httpClient, connectivity) }

    val healthApi: HealthApi by lazy { HealthApiImpl(jsonHttp) }

    /** The hub identity [com.jarvis.app.data.connect.ContractGuard] compares on every connect —
     * see its own interface doc for why it cannot live in Room or [connectionStore]. */
    val historyEpochStore: HistoryEpochStore by lazy { DataStoreHistoryEpochStore(appContext) }

    val authApi: AuthApi by lazy { AuthApiImpl(jsonHttp) }
    val connectionStore: ConnectionStore by lazy { DataStoreConnectionStore(appContext) }
    val secureTokenStore: SecureTokenStore by lazy { KeystoreTokenStore(appContext) }

    private val appQueryCacheDatabase by lazy { AppQueryCacheDatabase.open(appContext) }
    val appQueryCache: AppQueryCache by lazy { RoomAppQueryCache(appQueryCacheDatabase.queries()) }

    val sessionRepository: SessionRepository by lazy {
        SessionRepositoryImpl(
            authApi,
            connectionStore,
            secureTokenStore,
            messageCache,
            notifiedCursorStore,
            composerDraft,
            appQueryCache,
            appsCache,
        )
    }

    private val chatDatabase by lazy { ChatDatabase.open(appContext) }
    val messageCache: MessageCache by lazy { RoomMessageCache(chatDatabase, cacheDir = { appContext.cacheDir }) }

    /**
     * Link previews read pages on third-party hosts, so nothing here shares the app's own
     * [httpClient]: the preview clients are built from scratch, credential-free, and their
     * thumbnails load through their own image loader rather than [attachmentImageLoader], which
     * carries the hub token.
     */
    val linkPreviews: LinkPreviewSource by lazy {
        LinkPreviews(LinkPreviewDatabase.open(appContext).previews(), LinkPreviewFetcher()::fetch)
    }

    val linkPreviewImageLoader by lazy { linkPreviewImageLoader(appContext) }
    val historyApi: HistoryApi by lazy { HistoryApiImpl(jsonHttp) }

    val searchApi: SearchApi by lazy { SearchApiImpl(jsonHttp) }
    private val messagesApi: MessagesApi by lazy { MessagesApiImpl(jsonHttp) }
    private val commandsApi: CommandsApi by lazy { CommandsApiImpl(jsonHttp) }
    val commandsCache: CommandsCache by lazy { CommandsCache(commandsApi) }

    /** The one place that says where the app should go next for an EVENT — a pairing link
     * today, a tapped notification later; see its own doc for why a share does not feed it. */
    val navigationIntents: NavigationIntents by lazy { NavigationIntents() }

    /** Lives here rather than on a screen or a ViewModel because a request can arrive while the
     * composer is nowhere in the tree — see the class doc. */
    val composerRequests: ComposerRequests by lazy { ComposerRequests() }

    val composerDraft: ComposerDraft by lazy { ComposerDraft(DataStoreDraftStore(appContext), appScope) }
    val videoMedia: VideoMedia by lazy { VideoMedia(appContext, cacheDir = { appContext.cacheDir }) }
    val photoEditRenderer: PhotoEditRenderer by lazy {
        EditedPhotoRenderer(appContext.contentResolver, cacheDir = { appContext.cacheDir })
    }

    /** Copies a share's bytes in on [appScope], not a screen's: a share routinely arrives with a
     * rotation or a navigation right behind it, and the copy has to outlive both. */
    val shareIngest: ShareIngest by lazy {
        ShareIngest(
            resolver = appContext.contentResolver,
            cacheDir = { appContext.cacheDir },
            signedIn = { sessionRepository.currentSession() != null },
            requests = composerRequests,
            scope = appScope,
            describeVideo = { pick ->
                val video = videoMedia.probe(pick.uri)
                pick.copy(width = video.width, height = video.height, durationMs = video.durationMs, blurPreview = video.blurPreview)
            },
        )
    }
    private val appsApi: AppsApi by lazy { AppsApiImpl(jsonHttp) }
    private val appsManifestStore: AppsManifestStore by lazy { DataStoreAppsManifestStore(appContext) }
    val appsCache: AppsCache by lazy { AppsCache(appsApi, appsManifestStore) }
    val appOrderStore: AppOrderStore by lazy { DataStoreAppOrderStore(appContext) }
    val collectionLayoutStore: CollectionLayoutStore by lazy { DataStoreCollectionLayoutStore(appContext) }

    val themePreferenceStore: ThemePreferenceStore by lazy { DataStoreThemePreferenceStore(appContext) }
    val appQueryClient: AppQueryClient by lazy { AppQueryClientImpl(jsonHttp, appQueryCache) }
    val actionsApi: ActionsApi by lazy { ActionsApiImpl(jsonHttp) }
    val pushApi: PushApi by lazy { PushApiImpl(jsonHttp) }
    val pushTokenRegistrar: PushTokenRegistrar by lazy { PushTokenRegistrar(sessionRepository, pushApi) }

    /** How far a closed-app tickle's own notifications have gotten — see the interface doc for
     * why this outlives one sync (a process restart between two tickles is the normal case). */
    val notifiedCursorStore: NotifiedCursorStore by lazy { DataStoreNotifiedCursorStore(appContext) }

    /** The once-per-install `POST_NOTIFICATIONS` ask's own flag — see the interface doc. */
    val notificationPermissionStore: NotificationPermissionStore by lazy { DataStoreNotificationPermissionStore(appContext) }

    /** Reads a picked attachment's bytes for the upload side of sending — shared with
     * [blurPreviewEncoder], which reads through the same source rather than a second one. */
    private val attachmentUploadSource: AttachmentUploadSource by lazy { ContentResolverAttachmentSource(appContext) }
    private val blurPreviewEncoder: BlurPreviewEncoder by lazy { AttachmentBlurEncoder(attachmentUploadSource) }

    /** Where a sent voice note's temp recording lands once its upload confirms — see
     * [MessageSender]'s own KDoc for why that has to happen at all. */
    private val recordedAudioCache by lazy { RecordedAudioCache(cacheDir = { appContext.cacheDir }) }

    /** The same end state for a sent `file`-kind attachment, reached by copying [attachmentUploadSource]'s
     * bytes again rather than moving a file the app doesn't own — see [MessageSender]'s own KDoc. */
    private val sentFileCache by lazy { SentFileCache(cacheDir = { appContext.cacheDir }, attachmentSource = attachmentUploadSource) }

    private val messageSender by lazy {
        MessageSender(
            messageCache,
            messagesApi,
            sessionRepository,
            attachmentUploadSource,
            blurPreviewEncoder,
            recordedAudioCache,
            sentFileCache,
        )
    }

    val signalsApi: SignalsApi by lazy { SignalsApiImpl(jsonHttp) }
    val nextAlarmPreferenceStore: NextAlarmPreferenceStore by lazy {
        DataStoreNextAlarmPreferenceStore(appContext)
    }
    val nextAlarmSyncer: NextAlarmSyncer by lazy {
        NextAlarmSyncer(
            reader = AndroidNextAlarmReader(appContext),
            prefs = nextAlarmPreferenceStore,
            api = signalsApi,
            sessionRepository = sessionRepository,
            // Defer WorkManager.getInstance until schedule/cancel so building
            // this lazy never re-enters `workerFactory` during on-demand init.
            scheduler = WorkManagerNextAlarmScheduler { WorkManager.getInstance(appContext) },
        )
    }

    /** Hands WorkManager workers their constructor dependencies — see [JarvisApplication]. */
    val workerFactory: WorkerFactory by lazy {
        DelegatingWorkerFactory().apply {
            addFactory(SendWorkerFactory(messageSender))
            addFactory(NextAlarmSyncWorkerFactory { nextAlarmSyncer })
        }
    }
    val outbox: Outbox by lazy { Outbox(WorkManager.getInstance(appContext)) }

    /** The one send path — see its own KDoc. Lives here, not inside
     * [com.jarvis.app.ui.chat.ChatViewModel], so a caller with no `ViewModel` to hold can still
     * reach it. */
    val messageSubmitter: MessageSubmitter by lazy { MessageSubmitter(messageCache, outbox) }

    val eventStream: EventStream by lazy {
        EventStream(messageCache, historyApi, sessionRepository, ChatEventHandler(messageCache))
    }

    /**
     * Shares [httpClient]'s connection pool and adds the attachment auth interceptor on top
     * (architecture §6) — a second, unrelated [OkHttpClient][okhttp3.OkHttpClient] would be a
     * second token mechanism in spirit, even reading the same store. Every attachment fetch —
     * Coil's inline images and the file chip's download-to-cache alike — rides this one client.
     */
    private val attachmentHttpClient by lazy { attachmentAuthedClient(httpClient, sessionRepository) }

    val attachmentImageLoader by lazy {
        AttachmentImageLoaderFactory.create(appContext, attachmentHttpClient)
    }

    val attachmentFileDownloader by lazy { AttachmentFileDownloader(attachmentHttpClient) }

    /** [Notifier]'s own fetch-then-materialise collaborator for an image message's card picture
     * (`push.md` §15) — [attachmentImageLoader] and [sessionRepository]'s own base URL are Coil
     * and the hub's own concerns respectively, kept out of [Notifier] itself. [coilCacheReader]
     * over [attachmentImageLoader]'s own disk cache is the exact reader Share already reads
     * inline images through ([com.jarvis.app.ui.chat.ChatScreen]'s `coilCache`) — never a second
     * one that could disagree with it about what's cached. */
    private val notificationImageMaterializer by lazy {
        NotificationImageMaterializer(
            context = appContext,
            cacheDir = { appContext.cacheDir },
            baseUrl = { sessionRepository.currentSession()?.connection?.baseUrl },
            fetch = coilImageFetch(appContext, attachmentImageLoader),
            coilCache = coilCacheReader { attachmentImageLoader.diskCache },
        )
    }

    /** [Notifier.chatForeground] reads [eventStream]'s own flag rather than a second signal —
     * [EventStream.foreground]'s own doc has the reasoning. */
    val notifier: Notifier by lazy {
        Notifier(
            context = appContext,
            messageCache = messageCache,
            chatForeground = { eventStream.foreground.value },
            imageResolver = notificationImageMaterializer,
        )
    }

    /** The fullscreen viewer's own Save button — writes an image attachment into the device's
     * gallery. [appContext.cacheDir] is the same root every other attachment cache (the file
     * chip, a promoted voice note, Share) already reads and writes through
     * `attachmentCacheFile` — never a second cache directory that could disagree with theirs
     * about where one attachment's bytes already are. */
    val attachmentSaver by lazy {
        AttachmentSaver(cacheDir = { appContext.cacheDir }, mediaStoreWriter = mediaStoreWriter(appContext))
    }

    /** Outlives any one screen on purpose — a `ViewModel`'s own scope dies with it, and a voice
     * note must keep playing (or fetching) across whatever composable started it leaving. Never
     * cancelled: the process ending is this app's only "shut everything down." Non-private so
     * [com.jarvis.app.messaging.NotificationActionReceiver] can reach it via
     * [com.jarvis.app.JarvisApplication] — the one scope in this app already built to outlive
     * the caller that launched work on it, rather than a fresh `GlobalScope`. */
    val appScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Default) }

    val audioPlaybackController by lazy {
        AudioPlaybackController(
            scope = appScope,
            cacheDir = { appContext.cacheDir },
            downloader = attachmentFileDownloader,
        )
    }

    val blockActionCoordinator by lazy {
        BlockActionCoordinator(
            actionsApi = actionsApi,
            sessionRepository = sessionRepository,
            scope = appScope,
        )
    }

    val livePreferencesStore: LivePreferencesStore by lazy {
        DataStoreLivePreferencesStore(appContext)
    }

    val liveSessionController by lazy {
        LiveSessionController(
            context = appContext,
            scope = appScope,
            sessionRepository = sessionRepository,
            eventStream = eventStream,
            messageCache = messageCache,
            httpClient = httpClient,
            messagesApi = messagesApi,
            attachmentSource = attachmentUploadSource,
            preferencesStore = livePreferencesStore,
        )
    }
}
