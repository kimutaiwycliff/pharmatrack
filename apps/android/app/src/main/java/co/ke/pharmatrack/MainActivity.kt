package co.ke.pharmatrack

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import co.ke.pharmatrack.ui.Phase0Screen
import co.ke.pharmatrack.ui.PharmaTrackTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { PharmaTrackTheme { Phase0Screen() } }
    }
}
