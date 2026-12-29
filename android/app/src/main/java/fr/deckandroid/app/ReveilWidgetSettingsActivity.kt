package fr.deckandroid.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

class ReveilWidgetSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val context=LocalContext.current
            val scheme=if(android.os.Build.VERSION.SDK_INT>=31) {
                if(isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else if(isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme=scheme) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.systemBarsPadding().padding(20.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        Text("Réveil Courrier",style=MaterialTheme.typography.headlineMedium)
                        Text("Le widget affiche le sommaire de l’édition publique de Courrier international, avec sa date et les liens vers la source. Il ne consulte pas les articles eux-mêmes.")
                        Text("Une consultation quotidienne à partir de 6 h (heure de Paris), lorsque le réseau et Android le permettent. Le bouton ↻ peut demander une actualisation ; les limites du site sont respectées. Si le sommaire ne peut pas être vérifié, la dernière édition connue reste datée.")
                        Text("Trafic direct du téléphone vers le site public, sans connexion à un compte ni transmission vers un service externe. Les titres, liens et petites photos publiques associées (si vérifiables) sont gardés localement, hors sauvegarde. Aucun texte d’article ni original photo conservé. Un titre devient « Consulté » après l’ouverture demandée depuis le widget, pas après une lecture attestée.")
                        Button(modifier=Modifier.fillMaxWidth(),onClick={
                            val manager=AppWidgetManager.getInstance(context)
                            if(manager.isRequestPinAppWidgetSupported) manager.requestPinAppWidget(ComponentName(context,ReveilWidgetReceiver::class.java),null,null)
                            else Toast.makeText(context,"Appui long sur l’écran d’accueil > Widgets > Coccinelle.",Toast.LENGTH_LONG).show()
                        }) { Text("Ajouter le widget 4 × 3") }
                        OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={ReveilWidget.openSource(context)}) { Text("Ouvrir Réveil Courrier ↗") }
                        TextButton(onClick={finish()}) { Text("Retour à Coccinelle") }
                    }
                }
            }
        }
    }
}
