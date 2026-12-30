package fr.deckandroid.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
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

/** Settings for the lightweight media widget; does not request special access. */
class MediaWidgetSettingsActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        MediaNowWidget.refresh(this)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                        Text("Version légère : choisis une application en haut du widget, puis touche la carte centrale pour l’ouvrir. Shazam s’ouvre directement. Aucun accès aux notifications.")
                        Text("Android choisit le lecteur qui reçoit les touches précédent, lecture/pause et suivant, indépendamment de l’application sélectionnée. Coccinelle ne peut pas identifier ce lecteur, connaître son état, afficher son titre, sa pochette ou sa progression, ni garantir une commande de chapitre ou de saut de durée.")
                        OutlinedButton(onClick = {
                            val manager = AppWidgetManager.getInstance(context)
                            if (manager.isRequestPinAppWidgetSupported) manager.requestPinAppWidget(ComponentName(context, MediaNowWidgetReceiver::class.java), null, null)
                            else Toast.makeText(context, "Appui long sur l’écran d’accueil > Widgets > Coccinelle.", Toast.LENGTH_LONG).show()
                        }, modifier = Modifier.fillMaxWidth()) { Text("Ajouter le widget 4 × 3") }
                        Text("La carte ouvre l’application sélectionnée si elle est installée. Google Home gère tes appareils, ce n’est pas un lecteur. Shazam s’ouvre sans permission microphone dans Coccinelle ; active la reconnaissance au démarrage dans Shazam si tu la souhaites.")
                        Text("Selon le lecteur choisi par Android, les touches peuvent être ignorées (aucun média actif, Cast ou arrêt forcé). Pour démarrer une lecture, utilise d'abord le raccourci de ton lecteur.")
                        TextButton(onClick = { finish() }) { Text("Retour à Coccinelle") }
                    }
                }
            }
        }
    }
}
