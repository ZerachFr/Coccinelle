package fr.deckandroid.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext

/** Clear one-time OS consent; permission can be revoked at any time. */
class MediaWidgetSettingsActivity : ComponentActivity() {
    private var allowed by mutableStateOf(false)
    override fun onResume() {
        super.onResume()
        allowed = MediaWidgetSessions.accessGranted(this)
        MediaNowWidget.refresh(this)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        allowed = MediaWidgetSessions.accessGranted(this)
        setContent {
            val context = LocalContext.current
            val scheme = if (android.os.Build.VERSION.SDK_INT >= 31) {
                if (androidx.compose.foundation.isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else if (androidx.compose.foundation.isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.systemBarsPadding().padding(20.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Widget multimédia", style = MaterialTheme.typography.headlineMedium)
                        Text("Un seul accès local pour afficher et piloter le média en cours dans YouTube Music, Pocket Casts et Audible.")
                        Text("Android exige l’autorisation d’accès aux notifications pour accéder aux sessions de lecture des autres applications. Cette autorisation système est large ; Coccinelle ne lit aucun contenu de notification et n'enregistre ni n’envoie tes titres, pochettes ou données de lecture.")
                        Text(if (allowed) "✓ Accès aux sessions autorisé" else "Accès aux sessions non autorisé", color = MaterialTheme.colorScheme.primary)
                        Button(onClick = {
                            runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                                .onFailure { Toast.makeText(this@MediaWidgetSettingsActivity, "Ouvre Réglages Android > Accès aux notifications.", Toast.LENGTH_LONG).show() }
                        }, modifier = Modifier.fillMaxWidth()) { Text(if (allowed) "Gérer ou révoquer l’autorisation" else "Autoriser dans Android") }
                        OutlinedButton(onClick = {
                            val manager = AppWidgetManager.getInstance(context)
                            if (manager.isRequestPinAppWidgetSupported) manager.requestPinAppWidget(ComponentName(context, MediaNowWidgetReceiver::class.java), null, null)
                            else Toast.makeText(context, "Appui long sur l’écran d’accueil > Widgets > Coccinelle.", Toast.LENGTH_LONG).show()
                        }, modifier = Modifier.fillMaxWidth()) { Text("Ajouter le widget 4 × 3") }
                        Text("Les quatre raccourcis ouvrent les applications. La lecture se reprend via une session existante ; sinon ouvre le lecteur. Google Home gère tes appareils. Shazam s’ouvre sans permission microphone dans Coccinelle ; active la reconnaissance au démarrage dans Shazam si tu la souhaites.")
                        Text("Les commandes et la progression dépendent de ce que propose chaque lecteur ; après arrêt forcé, Android peut empêcher la reprise. La lecture Cast distante peut ne pas exposer toutes les commandes.")
                        TextButton(onClick = { finish() }) { Text("Retour à Coccinelle") }
                    }
                }
            }
        }
    }
}
