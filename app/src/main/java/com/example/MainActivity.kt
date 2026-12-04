package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.attemptAutoSignIn
import com.example.auth.signOut
import com.example.data.ai.MangaAiService
import com.example.data.remote.PosterSearchService
import com.example.data.repository.KomaListRepository
import com.example.firebase.configureAppCheck
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.KomaListScreen
import com.example.ui.theme.KomaListTheme
import com.example.viewmodel.KomaListViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1 (CRITICAL): Configure Firebase App Check with launch intent before any UI, ViewModel, or Firebase call
        configureAppCheck(this, intent)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )

        setContent {
            KomaListTheme {
                KomaListAppRoot()
            }
        }
    }
}

@Composable
private fun KomaListAppRoot() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { lazy { CredentialManager.create(context) } }

    var isBootstrapped by remember { mutableStateOf(false) }
    var currentUser by remember { mutableStateOf<FirebaseUser?>(null) }

    // Let Frame 0 complete immediately so WMS SurfaceSyncGroup completes in <16ms,
    // then warm Firebase Auth + Firestore on Dispatchers.IO before mounting data screens.
    LaunchedEffect(Unit) {
        withFrameNanos { }
        val initialUser = withContext(Dispatchers.IO) {
            val dbId = context.applicationContext.getString(R.string.firestore_database_id)
            runCatching {
                FirebaseFirestore.getInstance(dbId).apply {
                    try {
                        firestoreSettings = FirebaseFirestoreSettings.Builder()
                            .setLocalCacheSettings(PersistentCacheSettings.newBuilder().build())
                            .build()
                    } catch (_: IllegalStateException) {
                        // Firestore settings already configured on this instance
                    }
                }
            }
            Firebase.auth.currentUser
        }
        currentUser = initialUser
        isBootstrapped = true

        if (initialUser == null) {
            // Wait until the initial AuthScreen window sync has settled before invoking Credential Manager.
            delay(750L)
            if (Firebase.auth.currentUser == null) {
                attemptAutoSignIn(
                    context = context,
                    credentialManager = credentialManager.value,
                    onAuthSuccess = {
                        currentUser = Firebase.auth.currentUser
                    },
                    onUnauthenticated = {},
                    scope = scope
                )
            }
        }
    }

    DisposableEffect(isBootstrapped) {
        if (!isBootstrapped) {
            onDispose { }
        } else {
            val listener = FirebaseAuth.AuthStateListener { auth ->
                currentUser = auth.currentUser
            }
            Firebase.auth.addAuthStateListener(listener)
            onDispose { Firebase.auth.removeAuthStateListener(listener) }
        }
    }

    if (!isBootstrapped) {
        // Ultra-lightweight instant paper canvas for Frame 0
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        )
        return
    }

    val signedInUser = currentUser
    if (signedInUser == null) {
        AuthScreen(
            onAuthSuccess = {
                currentUser = Firebase.auth.currentUser
            }
        )
    } else {
        val uid = signedInUser.uid
        key(uid) {
            val komaViewModel: KomaListViewModel = viewModel(
                key = uid,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) {
                            "APPLICATION_KEY missing from CreationExtras"
                        }
                        val databaseId = app.getString(R.string.firestore_database_id)
                        val db = FirebaseFirestore.getInstance(databaseId)
                        KomaListViewModel(
                            repository = KomaListRepository(db),
                            aiService = MangaAiService(),
                            posterService = PosterSearchService(),
                            currentUserId = uid
                        )
                    }
                }
            )

            KomaListScreen(
                viewModel = komaViewModel,
                userDisplayName = signedInUser.displayName,
                userEmail = signedInUser.email,
                onSignOutClick = {
                    signOut(
                        credentialManager = credentialManager.value,
                        scope = scope,
                        onSignOutComplete = {
                            currentUser = null
                        }
                    )
                }
            )
        }
    }
}
