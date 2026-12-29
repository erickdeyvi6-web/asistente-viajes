package pe.asistente.viajes

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.abs

class OverlayService : Service() {

    companion object {
        var encendido by mutableStateOf(false)
            private set
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var ventana: WindowManager
    private var boton: TextView? = null
    private var activo = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
        } else if (boton == null) {
            crearBoton()
        }
        return START_NOT_STICKY
    }

    private fun crearBoton() {
        ventana = getSystemService(WINDOW_SERVICE) as WindowManager
        val lado = (64 * resources.displayMetrics.density).toInt()
        val params = WindowManager.LayoutParams(
            lado,
            lado,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 20
            y = 300
        }

        val vista = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 14f
        }
        pintar(vista, false)
        vista.setOnClickListener { cambiarEstado(!activo) }
        vista.setOnTouchListener(arrastre(params))

        ventana.addView(vista, params)
        boton = vista
        encendido = true

        // Siempre arranca en pausa
        cambiarEstado(false)
        scope.launch {
            dataStore.data.map { it[Claves.ACTIVO] ?: false }.distinctUntilChanged().collect {
                activo = it
                pintar(vista, it)
            }
        }
    }

    private fun arrastre(params: WindowManager.LayoutParams) = object : View.OnTouchListener {
        private var inicioX = 0
        private var inicioY = 0
        private var toqueX = 0f
        private var toqueY = 0f
        private var movido = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val margen = ViewConfiguration.get(v.context).scaledTouchSlop
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    inicioX = params.x
                    inicioY = params.y
                    toqueX = e.rawX
                    toqueY = e.rawY
                    movido = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - toqueX
                    val dy = e.rawY - toqueY
                    if (abs(dx) > margen || abs(dy) > margen) movido = true
                    if (movido) {
                        params.x = inicioX + dx.toInt()
                        params.y = inicioY + dy.toInt()
                        ventana.updateViewLayout(v, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (!movido) v.performClick()
            }
            return true
        }
    }

    private fun cambiarEstado(nuevo: Boolean) {
        scope.launch { dataStore.edit { it[Claves.ACTIVO] = nuevo } }
    }

    private fun pintar(vista: TextView, encendidoBot: Boolean) {
        vista.text = if (encendidoBot) "ON" else "PAUSA"
        vista.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(if (encendidoBot) "#2E7D32" else "#C62828"))
        }
    }

    override fun onDestroy() {
        boton?.let { ventana.removeView(it) }
        boton = null
        encendido = false
        scope.cancel()
        val app = applicationContext
        CoroutineScope(Dispatchers.IO).launch { app.dataStore.edit { it[Claves.ACTIVO] = false } }
        super.onDestroy()
    }
}
