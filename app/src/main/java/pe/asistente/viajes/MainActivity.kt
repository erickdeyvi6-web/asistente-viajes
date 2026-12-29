package pe.asistente.viajes

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

val Context.dataStore by preferencesDataStore(name = "ajustes")

object Claves {
    val PRECIO_MIN = stringPreferencesKey("precio_min")
    val KM_MIN = stringPreferencesKey("pago_km_min")
    val RECOJO_MAX = stringPreferencesKey("recojo_max")
    val BLANCA = stringPreferencesKey("lista_blanca")
    val NEGRA = stringPreferencesKey("lista_negra")
    val DELAY_MIN = stringPreferencesKey("delay_min")
    val DELAY_MAX = stringPreferencesKey("delay_max")
    val APPS = stringPreferencesKey("apps_permitidas")
    val ACTIVO = booleanPreferencesKey("bot_activo")
}

const val APPS_POR_DEFECTO = "com.ubercab.driver, sinet.startup.inDriver, com.didiglobal.driver"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { PantallaAjustes() }
            }
        }
    }
}

private data class Campo(
    val clave: Preferences.Key<String>,
    val etiqueta: String,
    val inicial: String,
    val numerico: Boolean = true
)

private val campos = listOf(
    Campo(Claves.PRECIO_MIN, "Precio mínimo por viaje (S/)", "8"),
    Campo(Claves.KM_MIN, "Pago mínimo por km (S/)", "1.5"),
    Campo(Claves.RECOJO_MAX, "Distancia máxima de recojo (km)", "2"),
    Campo(Claves.BLANCA, "Lista blanca (separada por comas)", "", false),
    Campo(Claves.NEGRA, "Lista negra (separada por comas)", "", false),
    Campo(Claves.DELAY_MIN, "Retraso mínimo (ms)", "400"),
    Campo(Claves.DELAY_MAX, "Retraso máximo (ms)", "900"),
    Campo(Claves.APPS, "Apps donde puede aceptar (paquetes)", APPS_POR_DEFECTO, false)
)

@Composable
private fun PantallaAjustes() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val valores = remember { mutableStateMapOf<Preferences.Key<String>, String>() }
    var cargado by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val prefs = context.dataStore.data.first()
        campos.forEach { valores[it.clave] = prefs[it.clave] ?: it.inicial }
        cargado = true
    }

    fun avisar(texto: String) = Toast.makeText(context, texto, Toast.LENGTH_LONG).show()

    fun numero(clave: Preferences.Key<String>) =
        valores[clave]?.trim()?.replace(',', '.')?.toDoubleOrNull()

    fun guardar() {
        val invalido = campos.filter { it.numerico }.any { (numero(it.clave) ?: -1.0) < 0 }
        if (invalido) return avisar("Revisa los campos numéricos")
        if (numero(Claves.DELAY_MIN)!! > numero(Claves.DELAY_MAX)!!) {
            return avisar("El retraso mínimo no puede superar al máximo")
        }
        scope.launch {
            context.dataStore.edit { prefs ->
                campos.forEach { prefs[it.clave] = valores[it.clave].orEmpty().trim() }
            }
            avisar("Ajustes guardados")
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Asistente Viajes PE", style = MaterialTheme.typography.headlineSmall)

        campos.forEach { campo ->
            OutlinedTextField(
                value = valores[campo.clave].orEmpty(),
                onValueChange = { valores[campo.clave] = it },
                label = { Text(campo.etiqueta) },
                enabled = cargado,
                singleLine = campo.numerico,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (campo.numerico) KeyboardType.Decimal else KeyboardType.Text
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Button(onClick = { guardar() }, enabled = cargado, modifier = Modifier.fillMaxWidth()) {
            Text("Guardar ajustes")
        }

        OutlinedButton(
            onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Abrir ajustes de Accesibilidad") }

        OutlinedButton(
            onClick = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                )
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Permitir mostrar sobre otras apps") }

        FilledTonalButton(
            onClick = {
                val servicio = Intent(context, OverlayService::class.java)
                when {
                    OverlayService.encendido -> context.stopService(servicio)
                    !Settings.canDrawOverlays(context) ->
                        avisar("Primero permite mostrar sobre otras apps")
                    else -> context.startService(servicio)
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (OverlayService.encendido) "Apagar botón flotante" else "Encender botón flotante")
        }
    }
}
