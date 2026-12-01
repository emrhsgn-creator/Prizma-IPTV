package com.prizma.iptv

import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.animation.AnimatorInflater
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.Locale

/** Canli yayinda donmadan sonra oynatmanin devam etmesi icin gereken arabellek. */
private const val LIVE_RESUME_MS = 10000

/**
 * Canli yayinda soket okuma zaman asimi.
 *
 * Olculen mekanizma: kaynak sessizce veri gondermeyi birakiyor, ExoPlayer
 * varsayilan 20 saniye boyunca bekliyor, bu sirada arabellek kuruyor ve
 * donma oluyor. Arabellek olculen en iyi durumda bile 18.6 sn'ye ciktigi
 * icin 20 saniyelik bir bekleme her sessizlikte arabellegi mutlaka
 * bitiriyordu. Esik arabellek derinliginin altina cekilince yeniden
 * baglanma, elde hala veri varken baslayabiliyor.
 *
 * Canli TS akisinda veri surekli akar; 8 saniyelik tam sessizlik saglikli
 * bir baglantida gorulmez. Baglanma zaman asimi (15 sn) ayri kalir, bu
 * yuzden yavas acilan kanallar etkilenmez.
 */
private const val LIVE_READ_TIMEOUT_MS = 8000

/**
 * Canli yayinda yeniden deneme gecikmesi.
 *
 * media3'un varsayilani min((hataSayisi - 1) * 1000, 5000): birkac hatadan
 * sonra her yeniden baglanmadan once 5 saniye bosuna bekleniyor. Olculen en
 * uzun veri boslugu 17.4 sn idi; 8 sn tespit + 5 sn bekleme + baglanma bunu
 * birebir aciklıyor. Canli yayinda sunucu hemen hazir oldugu icin bu bekleme
 * yalnizca kayip.
 */
private const val LIVE_RETRY_DELAY_MS = 1500L

/**
 * 403'te yeniden deneme yok.
 *
 * Xtream'de canli yayinda 403 ya "es zamanli baglanti sinirin doldu" ya da
 * kanal yayinda degil demektir; ikisi de birkac saniyede kendiliginden
 * duzelmez. Onceden 4 saniye bekleyip 3 kez deniyorduk, yani olu bir kanal
 * hesabin baglanti hakkini 12+ saniye tutuyordu ve bu sirada acilan baska
 * kanallar da 403 alabiliyordu.
 *
 * Cihazda olculen 403'ler (TELE 1 HD, beIN GURME HD) iki turda da ayni
 * kanallarda tekrarladi, yani gecici degiller. Artik hic denemiyoruz: hata
 * dogrudan kullaniciya doner, slot serbest kalir.
 */

/**
 * Canli yayinda yeniden deneme sayisi.
 *
 * media3'un canli progressive akis icin varsayilani 6. 300 ms'lik gecikmeyle
 * birlikte tek bir olu soket iki saniyede alti yeni baglanti aciyordu ve
 * baglanti sinirli hesaplarda butun kanallar 403 vermeye basliyordu.
 */
private const val LIVE_RETRY_COUNT = 3

/**
 * Kanal degisiminden sonra 403 icin bekleme.
 *
 * Yukaridaki "403'te yeniden deneme yok" karari kalici 403'ler icindi ve
 * hala gecerli: bu yol yalnizca kanal acildiktan sonraki ilk
 * SLOT_WAIT_WINDOW_MS icinde gelen 403'te devreye giriyor. Bir 403 yaniti
 * sunucuda slot tutmaz; bekleme sirasinda baglanti acik degil.
 */
private const val SLOT_WAIT_WINDOW_MS = 20_000L
private const val SLOT_WAIT_DELAY_MS = 4_000L
private const val SLOT_WAIT_TRIES = 3

/**
 * Canli yayinda oynatmanin durdugunu kabul etmeden once beklenen sure.
 *
 * Sunucu baglantiyi kapatmadan sessizce susarsa EOF gelmez, dolayisiyla
 * STATE_ENDED de gelmez: oynatici READY kalir ama konum ilerlemez. Bu esik
 * o durumu yakalar. Arabellek derinliginden (varsayilan 30 sn) kisa
 * tutuluyor ki arabellek tukenmeden once yeniden baglanma baslasin.
 */
private const val LIVE_STALL_TIMEOUT_MS = 6_000L

/**
 * Tukenmek uzere sayilan arabellek derinligi.
 *
 * Olcumde kesilme sirasi su: once veri durur, sonra ~15-26 saniye elde
 * kalan tamponla oynanir, ancak ondan sonra goruntu donar. Donmayi
 * bekleyip tepki vermek bu payi bosa harcamak demek.
 *
 * Arabellek bu esigin altina inmis VE artmiyorsa besleme kesilmis
 * demektir. O anda yeniden baglanirsak elde hala birkac saniyelik tampon
 * var ve kullanici cogu zaman hicbir kesinti gormez.
 *
 * Xtream HLS akislarinda segmentler genellikle 2 saniyedir; oynatici
 * normalde 3-4 segment onbellekler (6-8 sn). 5 saniyelik esik bu araliga
 * girip yanlis alarm uretiyordu: oynatici donmamis olsa da watchdog
 * seekToDefaultPosition cagirip yayini birkac saniye geri atiyordu.
 * 2 saniyeye dusurulunce yalnizca arabellek gercekten bos oldugunda tetiklenir.
 */
private const val LIVE_LOW_BUFFER_MS = 2_000L

/**
 * Yeniden baglanma denemeleri arasindaki artan bekleme.
 *
 * Ilk deneme beklemesiz: kullanicinin karsilastirdigi diger istemci de
 * kesintide hemen yeniden baglaniyor ve donma boylece gorunmez kaliyor.
 * Sonraki denemeler artiyor, son deger tekrarlanir. Pes etmiyoruz (mac
 * ortasinda kullanici ekranin basinda olabilir) ama 15 saniyeden sik
 * denemek de hesabin es zamanli baglanti haklarini tuketir.
 */
private val LIVE_RECOVER_DELAYS_MS = longArrayOf(0, 1_000, 3_000, 6_000, 15_000)

/**
 * Canli yayin icin kisa ve sabit yeniden deneme gecikmesi. Yeniden denenmemesi
 * gereken hatalarda (C.TIME_UNSET) varsayilan davranis korunur.
 */
@OptIn(UnstableApi::class)
private fun liveErrorPolicy(): LoadErrorHandlingPolicy =
    object : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(
            loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo
        ): Long {
            val base = super.getRetryDelayMsFor(loadErrorInfo)
            if (base == C.TIME_UNSET) return base
            val cause = loadErrorInfo.exception
            val code = (cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            // Kalici reddetmeler: denemek yalnizca baglanti slotu harcar.
            if (code == 403 || code == 401 || code == 404) return C.TIME_UNSET
            return LIVE_RETRY_DELAY_MS
        }

        override fun getMinimumLoadableRetryCount(dataType: Int): Int = LIVE_RETRY_COUNT
    }

private data class TrackOption(
    val label: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val selected: Boolean
)

/**
 * Kontrol çubuğundaki odaklanabilir her görünüme yüksek kontrastlı vurgu ve
 * büyüme uygular.
 *
 * Tema üzerinden android:selectableItemBackground'u değiştirmek yeterince
 * belirgin olmadı. Burada doğrudan görünümlere yazıyoruz; media3'un stil
 * isimlerine bağlı kalmadığı için sürüm değişse de çalışır.
 */
private fun applyTvFocusHighlight(view: View, isRoot: Boolean = true) {
    if (view is ViewGroup) {
        for (i in 0 until view.childCount) applyTvFocusHighlight(view.getChildAt(i), false)
    }
    // Kök PlayerView'in kendisi de odaklanabilir; ona vurgu koyarsak tüm
    // görüntünün üstüne renkli bir kutu çizilir.
    if (isRoot || !view.isFocusable) return

    // setBackground, çizilebilirin dolgusunu görünüme uygular ve mevcut dolguyu
    // sıfırlar; düğmelerin ikon boşluklarını korumak için yedekliyoruz.
    val l = view.paddingLeft
    val t = view.paddingTop
    val r = view.paddingRight
    val b = view.paddingBottom
    view.background = ContextCompat.getDrawable(view.context, R.drawable.tv_focus)
    view.setPadding(l, t, r, b)

    // Büyüme yalnızca düğmelere; ilerleme çubuğu tam genişlikte olduğu için
    // büyütülünce taşıyor.
    if (view is ImageView || view is TextView) {
        view.stateListAnimator =
            AnimatorInflater.loadStateListAnimator(view.context, R.animator.tv_focus_scale)
    }
}

object PlayerBus {
    var onKey: ((Int) -> Boolean)? = null
}

class PlayerActivity : ComponentActivity() {

    companion object {
        fun start(
            ctx: Context, url: String, title: String, section: String,
            id: String, icon: String, ext: String, resumable: Boolean
        ) {
            val i = Intent(ctx, PlayerActivity::class.java)
            i.putStringArrayListExtra("urls", arrayListOf(url))
            i.putStringArrayListExtra("titles", arrayListOf(title))
            i.putStringArrayListExtra("ids", arrayListOf(id))
            i.putStringArrayListExtra("icons", arrayListOf(icon))
            i.putStringArrayListExtra("exts", arrayListOf(ext))
            i.putExtra("section", section)
            i.putExtra("startIndex", 0)
            i.putExtra("resumable", resumable)
            ctx.startActivity(i)
        }

        fun startPlaylist(
            ctx: Context,
            urls: ArrayList<String>,
            titles: ArrayList<String>,
            ids: ArrayList<String>,
            icons: ArrayList<String>,
            exts: ArrayList<String>,
            startIndex: Int,
            section: String = "EPISODE",
            resumable: Boolean = true
        ) {
            val i = Intent(ctx, PlayerActivity::class.java)
            i.putStringArrayListExtra("urls", urls)
            i.putStringArrayListExtra("titles", titles)
            i.putStringArrayListExtra("ids", ids)
            i.putStringArrayListExtra("icons", icons)
            i.putStringArrayListExtra("exts", exts)
            i.putExtra("section", section)
            i.putExtra("startIndex", startIndex)
            i.putExtra("resumable", resumable)
            ctx.startActivity(i)
        }
    }

    /**
     * Oynatma boyunca Wi-Fi radyosunu uyanik tutar.
     *
     * FLAG_KEEP_SCREEN_ON ekrani acik tutuyor ama Wi-Fi radyosunu degil.
     * Cihazda olculen bir oruntu vardi: kopmalar yalnizca hicbir sey
     * cihaza dokunmadigi "sessiz" kosularda goruldu, adb'nin surekli
     * yokladigi izlemeli kosularda hic gorulmedi. Mac izlerken kumandaya
     * dokunmayan kullanici tam o duruma dusuyor.
     *
     * Bu bir hipotez: korelasyon olcum yonteminden de kaynaklanabilir.
     * Ama TV stick prize takili calisiyor, yani kilidin guc maliyeti yok
     * ve fayda ihtimali gercek.
     */
    private var wifiLock: WifiManager.WifiLock? = null

    private fun acquireWifiLock() {
        wifiLock = runCatching {
            val wm = applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wm.createWifiLock(mode, "PrizmaIPTV:playback").apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        acquireWifiLock()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = PrizmaAccent)) {
                PlayerScreen(
                    urls = intent.getStringArrayListExtra("urls") ?: arrayListOf(),
                    titles = intent.getStringArrayListExtra("titles") ?: arrayListOf(),
                    ids = intent.getStringArrayListExtra("ids") ?: arrayListOf(),
                    icons = intent.getStringArrayListExtra("icons") ?: arrayListOf(),
                    exts = intent.getStringArrayListExtra("exts") ?: arrayListOf(),
                    section = intent.getStringExtra("section").orEmpty(),
                    startIndex = intent.getIntExtra("startIndex", 0),
                    resumable = intent.getBooleanExtra("resumable", false)
                ) { finish() }
            }
        }
    }

    override fun onDestroy() {
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
        PlayerBus.onKey = null
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val handled = PlayerBus.onKey?.invoke(event.keyCode) ?: false
            if (handled) return true
        }
        return super.dispatchKeyEvent(event)
    }
}

// Kanal neden açılmadığını ayırt edebilmek için hata kodunun yanında
// sunucunun döndürdüğü HTTP durumunu ve asıl istisnayı da gösteriyoruz:
// HTTP 403/401 sunucu reddi, DECODING/PARSING ise çözücü ya da kap sorunu.
@OptIn(UnstableApi::class)
private fun errorDetail(e: PlaybackException): String {
    val cause = e.cause
    if (cause is HttpDataSource.InvalidResponseCodeException) {
        return when (cause.responseCode) {
            403 -> "Bağlantı sınırı doldu — eş zamanlı izleme sayısı aşıldı."
            404 -> "Kanal bulunamadı — yayın kaldırılmış olabilir."
            401 -> "Yetki hatası — oturum süresi dolmuş olabilir."
            503, 502 -> "Sunucu şu an meşgul, lütfen tekrar dene."
            else -> "Sunucu hatası (HTTP ${cause.responseCode})"
        }
    }
    val msg = cause?.message?.trim().orEmpty()
    return when {
        e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
        e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "Ağ bağlantısı kesildi, lütfen bekle..."
        e.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
        e.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ->
            "Video çözücü başlatılamadı."
        msg.contains("Source error", ignoreCase = true) ||
        msg.contains("Unable to connect", ignoreCase = true) ->
            "Yayın kaynağına bağlanılamadı."
        else -> "Oynatılamadı (${e.errorCodeName})"
    }
}

@OptIn(UnstableApi::class)
private fun collectTracks(tracks: Tracks, type: Int): List<TrackOption> {
    val out = ArrayList<TrackOption>()
    var gi = 0
    for (group in tracks.groups) {
        if (group.type == type) {
            for (ti in 0 until group.length) {
                val f = group.getTrackFormat(ti)
                val lang = f.language
                val name = when {
                    !f.label.isNullOrBlank() -> f.label!!
                    !lang.isNullOrBlank() && lang != "und" ->
                        Locale(lang).getDisplayLanguage(Locale.getDefault())
                            .replaceFirstChar { it.uppercase() }
                    type == C.TRACK_TYPE_VIDEO -> "Görüntü ${ti + 1}"
                    else -> "Kanal ${ti + 1}"
                }
                // Codec ve destek bilgisi teşhis için: cihaz bir ses ya da
                // görüntü biçimini (örneğin MPEG Layer II, MPEG-2 video)
                // çözemiyorsa iz listede görünür ama oynatılamaz.
                val extra = buildString {
                    when (type) {
                        C.TRACK_TYPE_AUDIO -> {
                            if (f.channelCount > 0) append(" · ${f.channelCount}ch")
                            f.sampleMimeType?.substringAfter('/')?.let { append(" · $it") }
                        }
                        C.TRACK_TYPE_VIDEO -> {
                            if (f.width > 0 && f.height > 0) append(" · ${f.width}x${f.height}")
                            f.sampleMimeType?.substringAfter('/')?.let { append(" · $it") }
                        }
                    }
                    if (!group.isTrackSupported(ti)) append(" · desteklenmiyor")
                }
                out.add(TrackOption(name + extra, gi, ti, group.isTrackSelected(ti)))
            }
        }
        gi++
    }
    return out
}

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    urls: List<String>,
    titles: List<String>,
    ids: List<String>,
    icons: List<String>,
    exts: List<String>,
    section: String,
    startIndex: Int,
    resumable: Boolean,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    var error by remember { mutableStateOf("") }
    var resizeIndex by remember { mutableIntStateOf(0) }
    var current by remember { mutableIntStateOf(startIndex) }
    var notice by remember { mutableStateOf("") }
    var showMenu by remember { mutableStateOf(false) }
    var showList by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var subSize by remember { mutableFloatStateOf(0.06f) }
    var tracks by remember { mutableStateOf<Tracks?>(null) }
    var viewRef by remember { mutableStateOf<PlayerView?>(null) }
    // Cubuk gorunur olunca dinleyici bunu true yapar. Onceden true
    // basliyordu: canli yayin dogrudan oynamaya basladiginda cubuk hic
    // gorunmedigi icin dinleyici tetiklenmiyor, deger true kaliyordu. Sonuc:
    // yukari/asagi ile kanal degistirme calismiyor, geri tusu ilk basista
    // gorunmeyen cubugu "kapatiyordu".
    var barVisible by remember { mutableStateOf(false) }
    var triedFallback by remember { mutableStateOf(false) }
    // Kanal degisiminden hemen sonra gelen 403 icin bekleme sayaci.
    var slotWaits by remember { mutableIntStateOf(0) }
    var slotWaitTick by remember { mutableIntStateOf(0) }
    var switchedAt by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    // Canli yayin kopmasindan sonra yeniden baglanma durumu.
    var recoverTick by remember { mutableIntStateOf(0) }
    var recoverAttempt by remember { mutableIntStateOf(0) }
    var recovering by remember { mutableStateOf(false) }
    val stats = remember { StallStats() }
    var diag by remember { mutableStateOf(Prefs.diagnostics(ctx)) }
    var hls by remember { mutableStateOf(Prefs.liveHls(ctx)) }
    var offsetSec by remember { mutableIntStateOf(Prefs.liveOffsetSeconds(ctx)) }

    val live = section == Section.LIVE.name
    val hasList = urls.size > 1
    val resizeModes = listOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT to "Sığdır",
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "Kırp",
        AspectRatioFrameLayout.RESIZE_MODE_FILL to "Ger"
    )

    fun idAt(i: Int) = ids.getOrNull(i).orEmpty()
    fun titleAt(i: Int) = titles.getOrNull(i).orEmpty()
    fun iconAt(i: Int) = icons.getOrNull(i).orEmpty()
    fun extAt(i: Int) = exts.getOrNull(i).orEmpty()

    val startAt = remember {
        if (resumable) Store.resumePosition(ctx, section, idAt(startIndex)) else 0L
    }

    val player = remember {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent("PrizmaIPTV/1.0")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(if (live) LIVE_READ_TIMEOUT_MS else 20000)
            .setTransferListener(object : TransferListener {
                override fun onTransferInitializing(
                    source: DataSource,
                    dataSpec: DataSpec,
                    isNetwork: Boolean
                ) = Unit

                override fun onTransferStart(
                    source: DataSource,
                    dataSpec: DataSpec,
                    isNetwork: Boolean
                ) = Unit

                override fun onBytesTransferred(
                    source: DataSource,
                    dataSpec: DataSpec,
                    isNetwork: Boolean,
                    bytesTransferred: Int
                ) {
                    val now = SystemClock.elapsedRealtime()
                    if (stats.firstByteAt == 0L) stats.firstByteAt = now
                    val prev = stats.lastByteAt
                    if (prev != 0L) {
                        val gap = now - prev
                        if (gap > stats.maxGapMs) stats.maxGapMs = gap
                        when {
                            gap > 8000 -> stats.gaps8.incrementAndGet()
                            gap > 6000 -> stats.gaps68.incrementAndGet()
                            gap > 4000 -> stats.gaps46.incrementAndGet()
                            gap > 2000 -> stats.gaps24.incrementAndGet()
                            else -> Unit
                        }
                    }
                    stats.lastByteAt = now
                    stats.bytes.addAndGet(bytesTransferred.toLong())
                }

                override fun onTransferEnd(
                    source: DataSource,
                    dataSpec: DataSpec,
                    isNetwork: Boolean
                ) = Unit
            })

        val extractors = DefaultExtractorsFactory()
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS)
            // Genis zaman damgasi taramasi.
            //
            // 0.5.3'te bunu canlida kapatmistim: 1500*188 = 282 KB, media3
            // varsayilaninin 13 kati ve her kanal acilisina gecikme ekliyor.
            // Gerekcem "canlida sure hesabi anlamsiz" idi, ama olculmus bir
            // kazanc yoktu ve tanilama katmani canli yayinda konumun sureye
            // esit gorundugunu ortaya cikardi (00:27 · 00:27), yani oynatici
            // canli akisa sonlu bir sure atfediyor. Zaman damgasi taramasi
            // tam o hesabi besliyor.
            //
            // Kaynagin ne zaman "bittigini" kovaladigimiz bir hatada, olculmemis
            // bir optimizasyon fazladan degisken demek. Ilk haline donuyor.
            .setTsExtractorTimestampSearchBytes(1500 * 188)

        val sec = Prefs.bufferSeconds(ctx).coerceAtLeast(5)
        // Canli yayinda VOD arabellegi kullanilirsa gecikme birikir.
        // Sunucu TS verisini burst halinde gonderince oynatici maxBuffer
        // kadar (varsayilan 60 sn) ileriden okur; bu gecikme dogrudan
        // kullaniciya yansir. Canli icin kucuk ve sabit bir arabellek
        // kullaniyoruz: WiFi titremesine karsi 10 sn yeterli, 20 sn
        // maksimumla uygulama gecikmesi 20 snin altinda kalir.
        val minMs = if (live) 15_000 else sec * 1000
        val maxMs = if (live) 40_000 else sec * 2000
        val resumeMs = if (live) 7_000 else 3000
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(minMs, maxMs, 1500, resumeMs)
            .build()

        ExoPlayer.Builder(ctx)
            .setLoadControl(loadControl)
            // Cihazda bir ses biçiminin çözücüsü hiç yoksa (örneğin MPEG
            // Layer II) FFmpeg çözücüsü devreye girsin. MODE_ON, önce cihazın
            // kendi çözücüsünü dener; yalnızca o yoksa FFmpeg'e düşer. Daha
            // önce sorun çıkaran setEnableDecoderFallback ile aynı şey değil:
            // o, çalışan bir çözücü hata verdiğinde başkasına geçiyordu.
            .setRenderersFactory(
                DefaultRenderersFactory(ctx).setExtensionRendererMode(
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                )
            )
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            // Canli yayinda kaynak bittiginde SIRADAKI KANALA GECME.
            //
            // Canli liste 81 kanallik bir calma listesi. Sunucu baglantiyi
            // kapatinca (EOF) ExoPlayer bunu "bu oge bitti" sayip otomatik
            // olarak siradaki kanala atliyordu: kullanici kanal degistirmedi,
            // yayin koptu. Ustelik calma listesinde STATE_ENDED yalnizca SON
            // ogeden sonra geldigi icin toparlanma kodu da hic tetiklenmiyordu.
            //
            // Bu bayrak her ogenin sonunda otomatik gecis yerine ENDED
            // uretiyor; boylece kopma toparlanma yoluna dusuyor ve ayni
            // kanala yeniden baglaniliyor. Kullanicinin kendi kanal
            // degistirmesi (seekTo ile acik indeks) etkilenmiyor.
            //
            // Dizilerde bolum gecisi korunuyor: bayrak yalnizca canlida acik.
            .setPauseAtEndOfMediaItems(live)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(http, extractors).apply {
                    if (live) setLoadErrorHandlingPolicy(liveErrorPolicy())
                }
            )
            .build().apply {
                // Hedef gecikme yalnizca canli kaynaklarda anlamli; ExoPlayer
                // oynatma hizini gorunmez olcude ayarlayarak bu degere yakinsar.
                // 0 secildiginde hic uygulanmaz, yani oynaticinin kendi secimi
                // korunur.
                val offsetSec = Prefs.liveOffsetSeconds(ctx)
                // HLS canli yayinda hedef gecikme: kullanici degeri ayarlamissa
                // onu kullan, yoksa 15 sn varsayilan. 15 sn, playlist boyutundan
                // bagimsiz olarak ExoPlayer'in canli kenara yakin baslamasini
                // saglar. 0 birakilirsa ExoPlayer kendi secimini yapar ve bu
                // cogunlukla 30-60 sn gecikmeli bir pozisyon olur.
                val hlsTargetMs = if (offsetSec > 0) offsetSec * 1000L else 15_000L
                setMediaItems(
                    urls.map { u ->
                        if (live) {
                            MediaItem.Builder()
                                .setUri(u)
                                .setLiveConfiguration(
                                    MediaItem.LiveConfiguration.Builder()
                                        .setTargetOffsetMs(hlsTargetMs)
                                        .build()
                                )
                                .build()
                        } else {
                            MediaItem.fromUri(u)
                        }
                    }
                )
                playWhenReady = true
                if (!Prefs.autoNext(ctx) && !live) {
                    repeatMode = Player.REPEAT_MODE_ONE
                }
                seekTo(startIndex, if (startAt > 0) startAt else 0L)
                prepare()
            }
    }

    fun jump(delta: Int) {
        if (!hasList) return
        val n = urls.size
        val target = ((player.currentMediaItemIndex + delta) % n + n) % n
        player.seekTo(target, 0L)
        // Hata sonrasi oynatici IDLE'da kalir; seekTo onu tek basina
        // yeniden baslatmaz. Bir kanal hata verince kanal degistirme
        // tamamen oluyor, oynaticidan cikip girmek gerekiyordu.
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.playWhenReady = true
    }

    DisposableEffect(locked, showMenu, showList, hasList, live, barVisible) {
        PlayerBus.onKey = handler@{ code ->
            if (showMenu || showList) return@handler false
            if (locked) {
                return@handler code != KeyEvent.KEYCODE_BACK
            }
            // Kontrol çubuğu açıkken yön tuşları çubuğun kendi odak gezinmesine
            // ait. Kısayollar bunları yutunca kullanıcı oynat/duraklat, ileri
            // sarma ve ayar düğmelerine kumandayla hiç ulaşamıyordu.
            if (barVisible) {
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                        return@handler false
                }
            }
            when (code) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (hasList) {
                        showList = true
                        true
                    } else false
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    // Tuketilmeli: false donunce ayni tus PlayerView'a da
                    // gidiyor, o da tiklama sayip cubugu hemen geri kapatiyor.
                    viewRef?.showController()
                    true
                }
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> {
                    jump(-1)
                    true
                }
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> {
                    jump(1)
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (live && hasList) {
                        jump(-1)
                        true
                    } else false
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (live && hasList) {
                        jump(1)
                        true
                    } else false
                }
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
                    showMenu = true
                    true
                }
                else -> false
            }
        }
        onDispose { PlayerBus.onKey = null }
    }

    LaunchedEffect(Unit) {
        if (startAt > 0) notice = "Kaldığın yerden devam ediliyor"
        var lastLiveId = ""
        while (true) {
            delay(10_000)
            val i = player.currentMediaItemIndex
            val d = player.duration
            if (live) {
                // Canli kanallar resumable=false aciliyor ve sureleri yok;
                // eski kosul (resumable && d > 0) yuzunden Son Izlenenler'e
                // hic dusmuyorlardi. En az 10 sn oynayan kanali bir kez kaydet.
                val id = idAt(i)
                if (player.isPlaying && id != lastLiveId) {
                    lastLiveId = id
                    Store.record(
                        ctx, section, id, titleAt(i), iconAt(i), extAt(i), 0L, 0L
                    )
                }
            } else if (resumable && d > 0) {
                // Store gecmisi bellekte tutuyor ve diske arka planda yaziyor;
                // bu cagri artik ana is parcacigini bloklamiyor, ayrica is
                // parcacigi degistirmeye de gerek kalmiyor.
                Store.record(
                    ctx, section, idAt(i), titleAt(i), iconAt(i), extAt(i),
                    player.currentPosition, d
                )
            }
        }
    }

    LaunchedEffect(notice) {
        if (notice.isNotEmpty()) {
            delay(2500)
            notice = ""
        }
    }

    /**
     * Kopan canli yayina yeniden baglanir.
     *
     * STATE_ENDED ya da nobetcinin tespit ettigi durma recoverTick'i
     * artirir; bu etki de artan bir bekleme sonrasi kaynagi bastan kurar.
     */
    LaunchedEffect(recoverTick) {
        if (recoverTick == 0) return@LaunchedEffect
        recovering = true
        val wait = LIVE_RECOVER_DELAYS_MS[
            recoverAttempt.coerceAtMost(LIVE_RECOVER_DELAYS_MS.lastIndex)
        ]
        recoverAttempt++
        delay(wait)
        // stop() acik kalan veri kaynagini ve soketi birakir. Olcumde
        // uygulamanin kapatmadigi CLOSE_WAIT soketleri gorulmustu; yeniden
        // baglanmadan once eskisini birakmak o birikmeyi onler.
        player.stop()
        player.seekToDefaultPosition(player.currentMediaItemIndex)
        player.prepare()
        player.playWhenReady = true
    }

    /** Kanal degisiminden sonraki 403'te bekleyip ayni kanali yeniden acar. */
    LaunchedEffect(slotWaitTick) {
        if (slotWaitTick == 0) return@LaunchedEffect
        delay(SLOT_WAIT_DELAY_MS)
        if (player.playbackState == Player.STATE_IDLE) {
            player.prepare()
            player.playWhenReady = true
        }
    }

    /**
     * Sessiz susma nobetcisi.
     *
     * Sunucu baglantiyi kapatmadan veri gondermeyi keserse EOF gelmez,
     * STATE_ENDED de gelmez: oynatici READY ve "oynuyor" gorunur ama konum
     * ilerlemez. Bu durum yalnizca konumu ornekleyerek anlasilir.
     */
    LaunchedEffect(live) {
        if (!live) return@LaunchedEffect
        var lastPos = -1L
        var lastBuffered = Long.MAX_VALUE
        var stuckSince = 0L
        while (true) {
            delay(2_000)
            val now = SystemClock.elapsedRealtime()
            val state = player.playbackState

            // Kullanici duraklattiysa nobet tutmuyoruz.
            if (!player.playWhenReady || state == Player.STATE_IDLE) {
                lastPos = -1L
                lastBuffered = Long.MAX_VALUE
                stuckSince = 0L
                continue
            }

            val stuck = when (state) {
                // Suresiz arabellek doldurma. Canli yayinda esik sure
                // boyunca arabellek dolamiyorsa kaynak beslemiyor demektir.
                // PlayerView'in gostergesi varsayilan olarak kapali oldugu
                // icin bu durum ekrana hic yansimiyordu: kullanici donmus
                // bir kare goruyor, uygulama ise sessizce bekliyordu.
                Player.STATE_BUFFERING -> true

                Player.STATE_READY -> {
                    // READY ve oynuyor gorunuyor ama konum ilerlemiyor:
                    // veri akisi kesilmis, soket ne kapanmis ne de zaman
                    // asimina ugramis. Okuma yapilmadigi icin zaman asimi
                    // hic islemez.
                    val pos = player.currentPosition
                    val frozen = pos == lastPos
                    lastPos = pos

                    // Goruntu daha donmadan yakalamak icin: arabellek
                    // esigin altina inmis ve artmiyorsa besleme kesilmis
                    // demektir. Elde hala birkac saniye varken yeniden
                    // baglanirsak kesinti ekrana hic yansimaz.
                    val buffered = player.totalBufferedDuration
                    val draining = buffered < LIVE_LOW_BUFFER_MS && buffered <= lastBuffered
                    lastBuffered = buffered

                    frozen || draining
                }

                else -> false
            }

            if (!stuck) {
                stuckSince = 0L
                continue
            }
            if (stuckSince == 0L) {
                stuckSince = now
            } else if (now - stuckSince >= LIVE_STALL_TIMEOUT_MS) {
                stuckSince = 0L
                lastPos = -1L
                lastBuffered = Long.MAX_VALUE
                recoverTick++
            }
        }
    }

    LaunchedEffect(speed) {
        player.playbackParameters = PlaybackParameters(speed)
    }

    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                val i = player.currentMediaItemIndex
                val url = urls.getOrNull(i).orEmpty()
                // 403 bir bicim sorunu degil, hesabin es zamanli baglanti
                // siniri. Bu durumda alternatif bicimi denemek yalnizca bir
                // slot daha harcar ve sinirin acilmasini geciktirir.
                val forbidden = (e.cause as? HttpDataSource.InvalidResponseCodeException)
                    ?.responseCode == 403
                // Oynayan bir canli yayin koptuysa ya da yeniden baglanma
                // suruyorsa kaynak hatasinda pes etmiyoruz: kopmayi izleyen
                // denemede sunucu eski baglantinin slotunu henuz birakmamis
                // oluyor ve 403 donuyor. Cihazda mac sirasinda olculdu: yeniden
                // baglanma 403 aldi, bu hata asagidaki "Oynatilamadi" dalina
                // dustu ve yayin kullanici geri cikana kadar donuk kaldi.
                // 2xxx ag ve HTTP kaynak hatalaridir; cozucu ya da bicim
                // hatasinda yeniden baglanmak bir sey degistirmez. 403 yaniti
                // sunucuda slot tutmadigi icin artan bekleme hesabi zorlamaz.
                if (live && e.errorCode in 2000..2999 && (recovering || stats.wasReady)) {
                    recoverTick++
                    return
                }
                // Tek baglantili hesapta onceki kanalin HLS oturumu sunucuda
                // birkac saniye daha sayiliyor; hemen acilan kanal 403 aliyor.
                // Cihazda olculdu: TV 8 kanal tusuyla gecince 403, bir dakika
                // sonra listeden acinca sorunsuz. Bu yuzden yalnizca kanal
                // degisiminden hemen sonraki 403'te, sinirli sayida bekleyip
                // tekrar deneniyor. Kalici 403 veren kanal en fazla
                // SLOT_WAIT_TRIES deneme harcar.
                if (live && forbidden && slotWaits < SLOT_WAIT_TRIES &&
                    (slotWaits > 0 ||
                        SystemClock.elapsedRealtime() - switchedAt < SLOT_WAIT_WINDOW_MS)
                ) {
                    slotWaits++
                    slotWaitTick++
                    notice = "Önceki bağlantının kapanması bekleniyor ($slotWaits/$SLOT_WAIT_TRIES)"
                    return
                }
                if (live && !triedFallback && !forbidden &&
                    (url.endsWith(".ts") || url.endsWith(".m3u8"))
                ) {
                    triedFallback = true
                    val alt = if (url.endsWith(".ts")) {
                        url.removeSuffix(".ts") + ".m3u8"
                    } else {
                        url.removeSuffix(".m3u8") + ".ts"
                    }
                    // setMediaItem tüm listeyi tek öğeye indiriyordu: sonrasında
                    // yukarı/aşağı ile kanal değiştirilemiyor, başlıklar kayıyordu.
                    // replaceMediaItem yalnızca bu kanalı değiştirir.
                    player.replaceMediaItem(i, MediaItem.fromUri(alt))
                    player.prepare()
                    player.playWhenReady = true
                    notice = "Alternatif format deneniyor"
                } else {
                    error = errorDetail(e)
                }
            }

            // Donma sayimi tanilama katmani icin. Oynatici READY olduktan
            // sonra tekrar BUFFERING'e dusmesi bir donmadir; ilk acilis degil.
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING ->
                        if (stats.wasReady && stats.startedAt == 0L) {
                            stats.stalls.intValue++
                            stats.startedAt = SystemClock.elapsedRealtime()
                        }
                    Player.STATE_READY -> {
                        if (stats.startedAt > 0L) {
                            stats.totalMs.longValue +=
                                SystemClock.elapsedRealtime() - stats.startedAt
                            stats.startedAt = 0L
                        }
                        stats.wasReady = true
                        // Baglanti geri geldi: artan beklemeyi sifirla.
                        recovering = false
                        recoverAttempt = 0
                    }
                    // Canli yayin bitmez.
                    //
                    // Sunucu baglantiyi kapattiginda soket CLOSE_WAIT'e
                    // duser ve okuma zaman asimina UGRAMAZ; temiz bir EOF
                    // doner. media3 bunu hata degil "yayin bitti" olarak
                    // yorumlar, yani onPlayerError tetiklenmez, yeniden
                    // deneme politikasi devreye girmez ve STATE_BUFFERING
                    // olmadigi icin gosterge de cikmaz.
                    //
                    // Cihazda olculen donma tam olarak buydu: veri akisi
                    // durdu, soketler CLOSE_WAIT'te kaldi, son kare
                    // ekranda dondu, log bos kaldi ve oynatici dakikalarca
                    // kendini toparlamadi. Hicbir yerde ele alinmadigi
                    // icin sessizce bekliyordu.
                    Player.STATE_ENDED -> if (live) recoverTick++
                }
            }

            /**
             * Oynaticinin kendi duraklatmasini yakalar.
             *
             * setPauseAtEndOfMediaItems(live) kanal atlamasini durdurdu ama
             * yerine sessiz bir duraklama koydu: kaynak bitince oynatici
             * STATE_READY'de kalip yalnizca playWhenReady'yi kapatiyor.
             * Yani STATE_ENDED hic gelmiyor ve nobetci de devreye girmiyor,
             * cunku nobetcinin ilk kontrolu "playWhenReady kapaliysa
             * kullanici duraklatmistir, karisma".
             *
             * Cihazdaki tanilama katmani tam bunu gosterdi: "Durum:
             * duraklatildi", arabellek 16 saniye dolu, veri boslugu 13
             * saniye, donma sayaci 0.
             *
             * END_OF_MEDIA_ITEM nedeni, kullanicinin duraklatmasiyla
             * oynaticinin kendi duraklatmasini kesin olarak ayiriyor.
             */
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (live && !playWhenReady &&
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
                ) {
                    recoverTick++
                }
            }

            override fun onTracksChanged(t: Tracks) {
                tracks = t
                // Hata sonrası boş iz listesi de geliyor; onunla hata mesajını
                // silersek kullanıcı nedeni hiç göremiyor.
                if (t.groups.isNotEmpty()) error = ""
            }

            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                val i = player.currentMediaItemIndex
                current = i
                error = ""
                triedFallback = false
                slotWaits = 0
                switchedAt = SystemClock.elapsedRealtime()
                recovering = false
                recoverAttempt = 0
                stats.reset()
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && hasList) {
                    notice = titleAt(i)
                }
            }
        }
        val analytics = object : AnalyticsListener {
            override fun onLoadError(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData,
                error: IOException,
                wasCanceled: Boolean
            ) {
                stats.loadErrors.intValue++
                val msg = error.message.orEmpty().take(40)
                stats.lastError.value =
                    error.javaClass.simpleName + (if (msg.isEmpty()) "" else " $msg")
            }
        }
        player.addAnalyticsListener(analytics)
        player.addListener(listener)
        onDispose {
            val i = player.currentMediaItemIndex
            val d = player.duration
            if (!live && resumable && d > 0) {
                Store.record(
                    ctx, section, idAt(i), titleAt(i), iconAt(i), extAt(i),
                    player.currentPosition, d
                )
            }
            player.removeAnalyticsListener(analytics)
            player.removeListener(listener)
            player.release()
        }
    }

    BackHandler {
        when {
            showList -> showList = false
            showMenu -> showMenu = false
            locked -> locked = false
            // Çubuk açıkken geri önce çubuğu kapatmalı; doğrudan oynatıcıdan
            // çıkmak istenmeyen bir sıçrama.
            barVisible -> {
                viewRef?.hideController()
                barVisible = false
            }
            else -> onBack()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                PlayerView(c).apply {
                    this.player = player
                    useController = true
                    // Varsayilan SHOW_BUFFERING_NEVER idi: arabellek
                    // dolarken ekranda hicbir isaret cikmiyordu, bu yuzden
                    // donma ile bekleme birbirinden ayirt edilemiyordu.
                    // Bu gosterge View tabanli, yani Compose'un yeniden
                    // cizim dongusunu beslemiyor.
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setShowSubtitleButton(true)
                    setShowNextButton(hasList)
                    setShowPreviousButton(hasList)
                    controllerShowTimeoutMs = 5000
                    keepScreenOn = true
                    isFocusable = true
                    isFocusableInTouchMode = true
                    requestFocus()
                    subtitleView?.setStyle(
                        CaptionStyleCompat(
                            android.graphics.Color.WHITE,
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                            android.graphics.Color.BLACK,
                            null
                        )
                    )
                    setControllerVisibilityListener(
                        PlayerView.ControllerVisibilityListener { vis ->
                            barVisible = vis == View.VISIBLE
                            // Çubuk ilk göründüğünde bazı görünümler henüz
                            // oluşturulmamış olabiliyor; her açılışta tekrar
                            // uyguluyoruz.
                            if (barVisible) applyTvFocusHighlight(this)
                        }
                    )
                    applyTvFocusHighlight(this)
                    viewRef = this
                }
            },
            update = { v ->
                v.resizeMode = resizeModes[resizeIndex].first
                v.useController = !locked
                v.subtitleView?.setFractionalTextSize(subSize)
            }
        )

        if (locked) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .clip(CircleShape)
                    .background(Color(0xAA000000))
                    .clickable {
                        locked = false
                        notice = "Kilit açıldı"
                    }
                    .size(44.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("🔓", fontSize = 16.sp)
            }
        } else {
            AnimatedVisibility(
                visible = barVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopStart)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xB3000000), Color.Transparent)
                            )
                        )
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RoundBtn("‹", 24.sp) { onBack() }
                    Spacer(Modifier.width(8.dp))
                    RoundBtn("🔒", 14.sp) {
                        locked = true
                        viewRef?.hideController()
                        notice = "Kilitlendi · sağ üstten aç"
                    }
                    Text(
                        titleAt(current),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 10.dp)
                    )
                    if (speed != 1f) {
                        Text(
                            "${speed}x",
                            color = PrizmaAccent,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                    if (hasList) {
                        RoundBtn("☰", 16.sp) { showList = true }
                        Spacer(Modifier.width(6.dp))
                    }
                    RoundBtn("⋮", 18.sp) { showMenu = true }
                }
            }
        }

        if (diag) {
            Box(Modifier.align(Alignment.TopStart)) {
                DiagOverlay(player, stats, live)
            }
        }

        if (notice.isNotEmpty()) {
            Text(
                notice,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 90.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xB3000000))
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            )
        }

        // Kopma sirasinda ekran sadece donuyordu; kullanici uygulamanin
        // calistigini bile anlayamiyordu. Sonsuz animasyonlu bir gosterge
        // yerine statik yazi: bos cizimi ayakta tutmasin.
        if (recovering && error.isEmpty()) {
            Text(
                if (recoverAttempt > 1) {
                    "Yayın koptu, yeniden bağlanılıyor… ($recoverAttempt)"
                } else {
                    "Yayın koptu, yeniden bağlanılıyor…"
                },
                color = Color(0xFFFFC46B),
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xCC000000))
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }

        if (error.isNotEmpty()) {
            Text(
                error,
                color = Color(0xFFFF6B6B),
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(0.8f)
            )
        }

        if (showList) {
            ChannelListPanel(
                titles = titles,
                current = current,
                live = live,
                onPick = { i ->
                    player.seekTo(i, 0L)
                    player.playWhenReady = true
                    showList = false
                },
                onDismiss = { showList = false }
            )
        }

        if (showMenu) {
            SettingsPanel(
                player = player,
                tracks = tracks,
                speed = speed,
                subSize = subSize,
                resizeLabel = resizeModes[resizeIndex].second,
                hasList = hasList,
                live = live,
                onSpeed = { speed = it },
                onSubSize = { subSize = it },
                onResize = { resizeIndex = (resizeIndex + 1) % resizeModes.size },
                diag = diag,
                onDiag = {
                    diag = it
                    Prefs.setDiagnostics(ctx, it)
                },
                hls = hls,
                onHls = {
                    hls = it
                    Prefs.setLiveHls(ctx, it)
                    notice = "Sonraki kanal açılışında geçerli"
                },
                offsetSec = offsetSec,
                onOffset = {
                    offsetSec = it
                    Prefs.setLiveOffsetSeconds(ctx, it)
                    notice = "Sonraki kanal açılışında geçerli"
                },
                onDismiss = { showMenu = false }
            )
        }
    }
}

/**
 * Compose ile cizilen oynatici denetimleri icin odak vurgusu.
 *
 * Kontrol cubugundaki R.drawable.tv_focus ile ayni gorunum: dolu mavi zemin,
 * kalin beyaz kenarlik ve buyume. Vurgu yalnizca media3'un View tabanli
 * cubuguna uygulanmisti; ust cubuk ve paneller Compose oldugu icin kumandayla
 * imlecin nerede oldugu anlasilmiyordu.
 *
 * Zemini de bu degistirici ciziyor (clip + background), boylece secili durum
 * ile odak ayni yerden gelir ve odak her zaman secili durumun uzerine biner.
 */
@Composable
private fun Modifier.playerFocus(
    shape: Shape,
    base: Color,
    scaleUp: Float = 1f
): Modifier {
    var focused by remember { mutableStateOf(false) }
    return this
        .onFocusChanged { focused = it.isFocused }
        .scale(if (focused) scaleUp else 1f)
        .border(
            width = if (focused) 3.dp else 0.dp,
            color = if (focused) Color.White else Color.Transparent,
            shape = shape
        )
        .clip(shape)
        .background(if (focused) Color(0xFF2F6FE0) else base)
}

@Composable
private fun RoundBtn(label: String, size: TextUnit, onClick: () -> Unit) {
    Box(
        Modifier
            .playerFocus(CircleShape, Color(0x77000000), scaleUp = 1.18f)
            .clickable(onClick = onClick)
            .size(38.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, style = TextStyle(fontSize = size))
    }
}

@Composable
private fun ChannelListPanel(
    titles: List<String>,
    current: Int,
    live: Boolean,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val listState = rememberLazyListState()
    val focusReq = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        listState.scrollToItem((current - 3).coerceAtLeast(0))
        runCatching { focusReq.requestFocus() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .clickable(onClick = onDismiss)
    ) {
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(330.dp)
                .background(Color(0xF20E1018))
                .clickable(enabled = false) { }
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1B2350))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (live) "Kanallar" else "Bölümler",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text("${titles.size}", color = Color(0xFF8A90A0), fontSize = 11.sp)
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(titles) { i, name ->
                    ChannelRow(
                        index = i,
                        name = name,
                        playing = i == current,
                        modifier = if (i == current) {
                            Modifier.focusRequester(focusReq)
                        } else {
                            Modifier
                        },
                        onClick = { onPick(i) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChannelRow(
    index: Int,
    name: String,
    playing: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }

    Row(
        modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .border(
                width = if (focused) 3.dp else 0.dp,
                color = if (focused) Color.White else Color.Transparent
            )
            .background(
                when {
                    focused -> Color(0xFF2F6FE0)
                    playing -> Color(0x264F8DF7)
                    else -> Color.Transparent
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "${index + 1}",
            color = Color(0xFF5D6472),
            fontSize = 10.sp,
            modifier = Modifier.width(30.dp)
        )
        Text(
            name,
            color = if (focused || playing) Color.White else Color(0xFFC3C8D4),
            fontSize = 12.sp,
            fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (playing) {
            Text("▶", color = PrizmaAccent, fontSize = 11.sp)
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun SettingsPanel(
    player: ExoPlayer,
    tracks: Tracks?,
    speed: Float,
    subSize: Float,
    resizeLabel: String,
    hasList: Boolean,
    live: Boolean,
    onSpeed: (Float) -> Unit,
    onSubSize: (Float) -> Unit,
    onResize: () -> Unit,
    diag: Boolean,
    onDiag: (Boolean) -> Unit,
    hls: Boolean,
    onHls: (Boolean) -> Unit,
    offsetSec: Int,
    onOffset: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val audio = remember(tracks) {
        tracks?.let { collectTracks(it, C.TRACK_TYPE_AUDIO) }.orEmpty()
    }
    val subs = remember(tracks) {
        tracks?.let { collectTracks(it, C.TRACK_TYPE_TEXT) }.orEmpty()
    }
    val video = remember(tracks) {
        tracks?.let { collectTracks(it, C.TRACK_TYPE_VIDEO) }.orEmpty()
    }
    val subsOff = remember(tracks) { subs.none { it.selected } }

    // Panel acildiginda odak oynaticida kaliyordu, bu yuzden kumandayla
    // panelin icinde hic hareket edilemiyordu. Calisan kanal listesi
    // panelinden tek farki buydu.
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(audio.isEmpty()) {
        runCatching { firstFocus.requestFocus() }
    }

    fun applyTrack(type: Int, opt: TrackOption?) {
        val t = tracks ?: return
        val b = player.trackSelectionParameters.buildUpon()
        b.clearOverridesOfType(type)
        if (opt == null) {
            b.setTrackTypeDisabled(type, true)
        } else {
            b.setTrackTypeDisabled(type, false)
            val group = t.groups.getOrNull(opt.groupIndex) ?: return
            b.addOverride(TrackSelectionOverride(group.mediaTrackGroup, opt.trackIndex))
        }
        player.trackSelectionParameters = b.build()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(onClick = onDismiss)
    ) {
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(310.dp)
                .background(Color(0xF21A1B23))
                .clickable(enabled = false) { }
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text(
                "Oynatıcı ayarları",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(14.dp))

            GroupTitle("Ses")
            if (audio.isEmpty()) {
                Text("Ses kanalı bulunamadı", color = Color(0xFF6E7686), fontSize = 12.sp)
            } else {
                audio.forEachIndexed { i, a ->
                    OptRow(
                        a.label,
                        a.selected,
                        if (i == 0) Modifier.focusRequester(firstFocus) else Modifier
                    ) { applyTrack(C.TRACK_TYPE_AUDIO, a) }
                }
            }

            Spacer(Modifier.height(14.dp))
            GroupTitle("Altyazı")
            OptRow(
                "Kapalı",
                subsOff,
                if (audio.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier
            ) { applyTrack(C.TRACK_TYPE_TEXT, null) }
            subs.forEach { s ->
                OptRow(s.label, s.selected) { applyTrack(C.TRACK_TYPE_TEXT, s) }
            }

            if (subs.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                GroupTitle("Altyazı boyutu")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.04f to "Küçük", 0.06f to "Orta", 0.09f to "Büyük")
                        .forEach { pair ->
                            Pill(pair.second, subSize == pair.first) { onSubSize(pair.first) }
                        }
                }
            }

            if (!live) {
                Spacer(Modifier.height(14.dp))
                GroupTitle("Oynatma hızı")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { v ->
                        Pill(if (v == 1f) "Normal" else "${v}x", speed == v) { onSpeed(v) }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            GroupTitle("Görüntü")
            if (video.isEmpty()) {
                Text("Görüntü izi bulunamadı", color = Color(0xFF6E7686), fontSize = 12.sp)
            } else {
                video.forEach { v ->
                    Text(v.label, color = Color(0xFFC3C8D4), fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
            OptRow("En-boy oranı: $resizeLabel", false) { onResize() }

            if (hasList) {
                Spacer(Modifier.height(14.dp))
                GroupTitle(if (live) "Kanal" else "Bölüm")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("◀ Önceki", false) { player.seekToPreviousMediaItem() }
                    Pill("Sonraki ▶", false) { player.seekToNextMediaItem() }
                }
                if (live) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Kumandada sağ ok ile kanal listesini açabilirsin.",
                        color = Color(0xFF6E7686),
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
            }

            if (live) {
                Spacer(Modifier.height(14.dp))
                GroupTitle("Canlı yayın kaynağı")
                OptRow("HLS (m3u8) · varsayılan", hls) { onHls(true) }
                OptRow("TS", !hls) { onHls(false) }
                Text(
                    "HLS parçaları ayrı ayrı indirir; yayın koptuğunda uygulama " +
                        "yeniden bağlanırken görüntü geri sıçramaz. TS ise tek " +
                        "sürekli bağlantıdır: kopmayı daha hızlı fark ettirir, ama " +
                        "her yeniden bağlanmada sunucu kendi tamponunun başından " +
                        "gönderdiği için 1-2 saniyelik geri sıçrama olur. Sık kopan " +
                        "bir sağlayıcıda bu sürekli tekrar gibi görünür. Emin " +
                        "değilsen HLS'te kal.",
                    color = Color(0xFF6E7686),
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )

                if (hls) {
                    Spacer(Modifier.height(10.dp))
                    GroupTitle("Canlı gecikme")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            0 to "Otomatik",
                            10 to "10 sn",
                            20 to "20 sn",
                            30 to "30 sn"
                        ).forEach { (v, label) ->
                            Pill(label, offsetSec == v) { onOffset(v) }
                        }
                    }
                    Text(
                        "Düşürdüğün her saniye, donmaya karşı yastıktan bir " +
                            "saniye eksiltir. Donma başlarsa bir üst kademeye çık.",
                        color = Color(0xFF6E7686),
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            GroupTitle("Tanılama")
            OptRow("Tanılama katmanı", diag) { onDiag(!diag) }
            Text(
                "Donma sayısı, arabellek doluluğu, ağ hızı ve düşen kareyi " +
                    "ekranda gösterir. Donan bir kanalda açıp okursan sorunun " +
                    "ağdan mı çözücüden mi geldiği belli olur.",
                color = Color(0xFF6E7686),
                fontSize = 10.sp,
                lineHeight = 14.sp
            )

            Spacer(Modifier.height(20.dp))
            Text(
                "Geri tuşu paneli kapatır.",
                color = Color(0xFF6E7686),
                fontSize = 10.sp
            )
        }
    }
}

/**
 * Donma (rebuffer) sayaci. Kanal degistiginde sifirlanir; boylece ekrandaki
 * sayilar hep izlenen kanala ait olur.
 */
private class StallStats {
    val stalls = mutableIntStateOf(0)
    val totalMs = mutableLongStateOf(0L)

    // Donmanin kaynagini ayirmak icin: baglanti kopuyorsa yukleme hatasi
    // sayaci donma sayisiyla birlikte artar. Hic artmiyorsa veri geliyor
    // ama yeterince hizli gelmiyor demektir.
    val loadErrors = mutableIntStateOf(0)
    val lastError = mutableStateOf("")

    // Yukleme is parcacigindan yazildigi icin Compose durumu degil atomik
    // sayac. Ilk bayt zamaniyla birlikte ortalama gercek hizi verir; bu,
    // yayinin kendi bit hizini olcmenin tek yolu (TS akisinda Format.bitrate
    // bos geliyor).
    val bytes = AtomicLong(0L)

    @Volatile
    var firstByteAt = 0L

    // Iki bayt arasindaki en uzun sessizlik. Donmanin okuma zaman asimiyla
    // mi sinirlandigini dogrudan gosterir.
    @Volatile
    var lastByteAt = 0L

    @Volatile
    var maxGapMs = 0L

    // Bosluklarin dagilimi. 8 sn zaman asimindan kisa olanlar dogal
    // beklemeler; 8 sn ustu olanlar zaman asimi + yeniden baglanma. 6-8
    // kovasi doluysa esik dogal davranisi kesiyor demektir.
    val gaps24 = AtomicInteger(0)
    val gaps46 = AtomicInteger(0)
    val gaps68 = AtomicInteger(0)
    val gaps8 = AtomicInteger(0)

    var startedAt = 0L
    var wasReady = false

    fun reset() {
        stalls.intValue = 0
        totalMs.longValue = 0L
        loadErrors.intValue = 0
        lastError.value = ""
        bytes.set(0L)
        firstByteAt = 0L
        lastByteAt = 0L
        maxGapMs = 0L
        gaps24.set(0)
        gaps46.set(0)
        gaps68.set(0)
        gaps8.set(0)
        startedAt = 0L
        wasReady = false
    }
}

private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)

/**
 * Donmanin nedenini tahmin etmeden ayirt edebilmek icin oynaticinin canli
 * olculerini ekrana yazar. Uc durum birbirinden net ayrilir:
 *
 *  - Arabellek donma aninda 0'a duserse: ag/sunucu yetismiyor.
 *  - Arabellek doluyken donuyorsa ve dusen kare artiyorsa: cozucu yetismiyor.
 *  - Arabellek ayarlanan degerin cok altinda takiliyorsa: bayt siniri baglayici.
 */
@OptIn(UnstableApi::class)
@Composable
private fun DiagOverlay(player: ExoPlayer, stats: StallStats, live: Boolean) {
    val ctx = LocalContext.current
    val bw = remember { DefaultBandwidthMeter.getSingletonInstance(ctx) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            tick++
        }
    }

    val text = remember(tick) {
        val v = player.videoFormat
        val a = player.audioFormat
        val dropped = player.videoDecoderCounters?.droppedBufferCount ?: 0
        val durum = when (player.playbackState) {
            Player.STATE_BUFFERING -> "ARABELLEK"
            Player.STATE_READY -> if (player.isPlaying) "oynatiliyor" else "duraklatildi"
            Player.STATE_IDLE -> "bosta"
            else -> "bitti"
        }
        buildString {
            appendLine("TANILAMA  ·  arabellek ayari ${Prefs.bufferSeconds(ctx)} sn")
            appendLine("Durum: $durum")
            appendLine("Arabellek: ${fmt1(player.totalBufferedDuration / 1000.0)} sn")
            appendLine("Ag hizi: ${fmt1(bw.bitrateEstimate / 1_000_000.0)} Mbps")
            if (v != null) {
                val res = if (v.width > 0) "${v.width}x${v.height}" else "?"
                val fps = if (v.frameRate > 0f) " @${fmt1(v.frameRate.toDouble())}" else ""
                val br = if (v.bitrate > 0) " ${fmt1(v.bitrate / 1_000_000.0)}Mbps" else ""
                appendLine("Goruntu: ${v.sampleMimeType?.substringAfter('/') ?: "?"} $res$fps$br")
            } else {
                appendLine("Goruntu: yok")
            }
            if (a != null) {
                val ch = if (a.channelCount > 0) " ${a.channelCount}ch" else ""
                val sr = if (a.sampleRate > 0) " ${a.sampleRate / 1000}kHz" else ""
                appendLine("Ses: ${a.sampleMimeType?.substringAfter('/') ?: "?"}$ch$sr")
            } else {
                appendLine("Ses: yok")
            }
            appendLine("Dusen kare: $dropped")
            val mb = stats.bytes.get() / 1_000_000
            val secs = if (stats.firstByteAt > 0L) {
                (SystemClock.elapsedRealtime() - stats.firstByteAt) / 1000.0
            } else {
                0.0
            }
            val avg = if (secs > 1.0) stats.bytes.get() * 8.0 / secs / 1_000_000 else 0.0
            appendLine("Indirilen: $mb MB · ort ${fmt1(avg)} Mbps")
            val gapNow = if (stats.lastByteAt > 0L) {
                (SystemClock.elapsedRealtime() - stats.lastByteAt) / 1000.0
            } else {
                0.0
            }
            appendLine(
                "Veri boslugu: ${fmt1(gapNow)} sn · en uzun " +
                    "${fmt1(stats.maxGapMs / 1000.0)} sn"
            )
            appendLine(
                "Bosluk 2-4/4-6/6-8/8+: ${stats.gaps24.get()}/" +
                    "${stats.gaps46.get()}/${stats.gaps68.get()}/${stats.gaps8.get()}"
            )
            appendLine(
                "Yukleme hatasi: ${stats.loadErrors.intValue}" +
                    if (live) {
                        " · esik ${LIVE_RESUME_MS / 1000}/" +
                            "${LIVE_READ_TIMEOUT_MS / 1000} sn"
                    } else {
                        ""
                    }
            )
            val le = stats.lastError.value
            if (le.isNotEmpty()) appendLine("Son hata: $le")
            player.currentMediaItem?.localConfiguration?.uri?.lastPathSegment
                ?.substringAfterLast('.', "")
                ?.takeIf { it.isNotEmpty() }
                ?.let { appendLine("Bicim: $it") }
            append("DONMA: ${stats.stalls.intValue} kez · ${fmt1(stats.totalMs.longValue / 1000.0)} sn")
            if (live) {
                val off = player.currentLiveOffset
                if (off != C.TIME_UNSET) append("\nCanli sapma: ${fmt1(off / 1000.0)} sn")
            }
        }
    }

    Text(
        text,
        color = Color(0xFF8FE388),
        fontSize = 11.sp,
        lineHeight = 15.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier
            .padding(top = 64.dp, start = 12.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xCC000000))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    )
}

@Composable
private fun GroupTitle(t: String) {
    Text(t, color = PrizmaAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun OptRow(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier
            .fillMaxWidth()
            .playerFocus(
                RoundedCornerShape(6.dp),
                if (selected) Color(0x334F8DF7) else Color.Transparent
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            color = if (selected) Color.White else Color(0xFFC3C8D4),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (selected) Text("✓", color = PrizmaAccent, fontSize = 12.sp)
    }
}

@Composable
private fun Pill(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (selected) Color.White else Color(0xFFC3C8D4),
        fontSize = 11.sp,
        modifier = Modifier
            .playerFocus(
                RoundedCornerShape(14.dp),
                if (selected) PrizmaAccent.copy(alpha = 0.4f) else Color(0xFF23242E),
                scaleUp = 1.12f
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    )
}
