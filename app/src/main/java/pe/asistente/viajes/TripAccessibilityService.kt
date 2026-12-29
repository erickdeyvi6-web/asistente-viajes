package pe.asistente.viajes

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.Normalizer
import kotlin.random.Random

private const val TAG = "AsistenteViajes"

private val REGEX_PRECIO = Regex("""S/\.?\s*(\d+(?:[.,]\d{1,2})?)""", RegexOption.IGNORE_CASE)
private val REGEX_DISTANCIA =
    Regex("""(\d+(?:[.,]\d+)?)\s*(km|m)\b(?!/)""", RegexOption.IGNORE_CASE)
private val REGEX_BOTON = Regex("""(aceptar|accept)( viaje| solicitud| por .*)?""")

private fun normalizar(texto: String): String =
    Normalizer.normalize(texto, Normalizer.Form.NFD)
        .replace(Regex("""\p{Mn}+"""), "")
        .lowercase()
        .replace(Regex("""[^a-z0-9]+"""), " ")
        .trim()

private fun decimal(texto: String) = texto.replace(',', '.').toDouble()

private data class Config(
    val activo: Boolean,
    val precioMin: Double,
    val kmMin: Double,
    val recojoMax: Double,
    val blanca: List<String>,
    val negra: List<String>,
    val delayMin: Long,
    val delayMax: Long,
    val apps: Set<String>
)

private fun Preferences.aConfig(): Config? {
    fun num(clave: Preferences.Key<String>) = this[clave]?.replace(',', '.')?.toDoubleOrNull()
    fun lista(clave: Preferences.Key<String>) =
        this[clave].orEmpty().split(",").map(::normalizar).filter { it.isNotEmpty() }

    // Sin ajustes guardados no se acepta nada
    return Config(
        activo = this[Claves.ACTIVO] ?: false,
        precioMin = num(Claves.PRECIO_MIN) ?: return null,
        kmMin = num(Claves.KM_MIN) ?: return null,
        recojoMax = num(Claves.RECOJO_MAX) ?: return null,
        blanca = lista(Claves.BLANCA),
        negra = lista(Claves.NEGRA),
        delayMin = num(Claves.DELAY_MIN)?.toLong() ?: return null,
        delayMax = num(Claves.DELAY_MAX)?.toLong() ?: return null,
        apps = (this[Claves.APPS] ?: APPS_POR_DEFECTO)
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    )
}

private data class Oferta(val firma: String, val boton: AccessibilityNodeInfo)

class TripAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())
    private var config: Config? = null
    private var pendiente: String? = null
    private var ultimaFirma: String? = null
    private var ultimoClic = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        scope.launch {
            dataStore.edit { it[Claves.ACTIVO] = false }
            dataStore.data.collect {
                config = it.aConfig()
                if (config?.activo != true) cancelar()
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val cfg = config ?: return
        if (!cfg.activo || pendiente != null) return
        val oferta = evaluar(cfg) ?: return

        val reciente = SystemClock.elapsedRealtime() - ultimoClic < 10_000
        if (reciente && oferta.firma == ultimaFirma) return

        pendiente = oferta.firma
        val desde = minOf(cfg.delayMin, cfg.delayMax)
        val hasta = maxOf(cfg.delayMin, cfg.delayMax)
        handler.postDelayed({ aceptar(oferta.firma) }, Random.nextLong(desde, hasta + 1))
    }

    private fun aceptar(firma: String) {
        pendiente = null
        val cfg = config ?: return
        if (!cfg.activo) return
        // Se vuelve a leer: la oferta pudo cambiar o desaparecer durante la espera
        val oferta = evaluar(cfg) ?: return
        if (oferta.firma != firma) return

        ultimaFirma = firma
        ultimoClic = SystemClock.elapsedRealtime()
        pulsar(oferta.boton)
        Log.i(TAG, "Aceptado: $firma")
    }

    private fun evaluar(cfg: Config): Oferta? {
        val raiz = rootInActiveWindow ?: return null
        if (raiz.packageName?.toString() !in cfg.apps) return null

        val textos = mutableListOf<String>()
        var boton: AccessibilityNodeInfo? = null

        fun recorrer(nodo: AccessibilityNodeInfo) {
            if (nodo.isVisibleToUser) {
                val texto = (nodo.text ?: nodo.contentDescription)?.toString()
                if (!texto.isNullOrBlank()) {
                    textos.add(texto)
                    if (REGEX_BOTON.matches(normalizar(texto))) boton = nodo
                }
            }
            for (i in 0 until nodo.childCount) nodo.getChild(i)?.let(::recorrer)
        }
        recorrer(raiz)

        val botonAceptar = boton ?: return null
        val pantalla = textos.joinToString("\n")

        // Con varios precios distintos no se sabe cuál es el del pedido: no se acepta
        val precio = REGEX_PRECIO.findAll(pantalla)
            .map { decimal(it.groupValues[1]) }.distinct().toList()
            .singleOrNull() ?: return null

        // Se asume: 1ra distancia = recojo, 2da = viaje
        val distancias = REGEX_DISTANCIA.findAll(pantalla).map {
            val valor = decimal(it.groupValues[1])
            if (it.groupValues[2].lowercase() == "m") valor / 1000 else valor
        }.toList()
        if (distancias.size != 2) return null
        val (recojo, viaje) = distancias
        val total = recojo + viaje

        if (precio < cfg.precioMin) return null
        if (recojo > cfg.recojoMax) return null
        if (total <= 0 || precio / total < cfg.kmMin) return null

        val zona = " ${normalizar(pantalla)} "
        if (cfg.negra.any { zona.contains(" $it ") }) return null
        if (cfg.blanca.isNotEmpty() && cfg.blanca.none { zona.contains(" $it ") }) return null

        return Oferta("$precio|$recojo|$viaje", botonAceptar)
    }

    private fun pulsar(nodo: AccessibilityNodeInfo) {
        var actual: AccessibilityNodeInfo? = nodo
        while (actual != null && !actual.isClickable) actual = actual.parent
        if (actual?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return

        // Respaldo: toque en el centro (requiere canPerformGestures="true")
        val zona = Rect().also { nodo.getBoundsInScreen(it) }
        if (zona.isEmpty) return
        val camino = Path().apply { moveTo(zona.exactCenterX(), zona.exactCenterY()) }
        val gesto = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(camino, 0, 60))
            .build()
        dispatchGesture(gesto, null, null)
    }

    private fun cancelar() {
        handler.removeCallbacksAndMessages(null)
        pendiente = null
    }

    override fun onInterrupt() = cancelar()

    override fun onDestroy() {
        cancelar()
        scope.cancel()
        super.onDestroy()
    }
}
