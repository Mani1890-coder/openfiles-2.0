package org.openfiles.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import org.openfiles.app.ui.OpenFilesRoot
import org.openfiles.app.ui.theme.OpenFilesTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Required on Android 16: apps targeting API 36 can no longer opt out of edge-to-edge.
        enableEdgeToEdge()
        setContent {
            OpenFilesTheme {
                OpenFilesRoot()
            }
        }
    }
}
