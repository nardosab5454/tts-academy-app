package com.example.base

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
abstract class FirestoreEmulatorTestBase {

  protected lateinit var firestore: FirebaseFirestore
  protected lateinit var auth: FirebaseAuth
  protected lateinit var databaseId: String

  @Before
  open fun setUpFirebase() {
    val emulatorAvailable = try {
      java.net.Socket().use { it.connect(java.net.InetSocketAddress(EMULATOR_HOST, FIRESTORE_PORT), 1500) }
      java.net.Socket().use { it.connect(java.net.InetSocketAddress(EMULATOR_HOST, AUTH_PORT), 1500) }
      true
    } catch (_: Exception) {
      false
    }
    org.junit.Assume.assumeTrue("Firestore/Auth emulators are not running on ports $FIRESTORE_PORT/$AUTH_PORT, skipping integration tests", emulatorAvailable)

    val context = ApplicationProvider.getApplicationContext<Context>()
    val resId = context.resources.getIdentifier("firestore_database_id", "string", context.packageName)
    databaseId = if (resId != 0) context.getString(resId) else "ai-studio-android-ttsacade-83155dbd-f660-46c6-82f5-2d6ada94d7c9"

    val app = if (FirebaseApp.getApps(context).isEmpty()) {
      val newApp = FirebaseApp.initializeApp(
        context,
        FirebaseOptions.Builder()
          .setApplicationId("com.aistudio.ttsacademy.krvmtq")
          .setProjectId(PROJECT_ID)
          .setApiKey("fake-api-key-for-emulator")
          .build()
      )
      val newFirestore = FirebaseFirestore.getInstance(newApp, databaseId)
      newFirestore.useEmulator(EMULATOR_HOST, FIRESTORE_PORT)
      newFirestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
        .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
        .build()

      val newAuth = FirebaseAuth.getInstance(newApp)
      try { newAuth.useEmulator(EMULATOR_HOST, AUTH_PORT) } catch (_: Exception) {}
      newApp
    } else {
      FirebaseApp.getInstance()
    }

    firestore = FirebaseFirestore.getInstance(app, databaseId)
    try { firestore.useEmulator(EMULATOR_HOST, FIRESTORE_PORT) } catch (_: Exception) {}
    auth = FirebaseAuth.getInstance(app)
    try { auth.useEmulator(EMULATOR_HOST, AUTH_PORT) } catch (_: Exception) {}
  }

  @After
  open fun tearDownFirebase() {
    if (::auth.isInitialized) {
      try { auth.signOut() } catch (_: Exception) {}
    }
  }

  protected suspend fun signInTestUser(email: String): String = withContext(Dispatchers.IO) {
    withTimeout(AUTH_TIMEOUT_MS) {
      val result = try {
        auth.signInWithEmailAndPassword(email, DEFAULT_PASSWORD).await()
      } catch (_: Exception) {
        try {
          auth.createUserWithEmailAndPassword(email, DEFAULT_PASSWORD).await()
        } catch (_: Exception) {
          auth.signInWithEmailAndPassword(email, DEFAULT_PASSWORD).await()
        }
      }
      checkNotNull(result.user?.uid) { "User auth failed" }
    }
  }

  protected suspend fun signInVerifiedTestUser(email: String): String = withContext(Dispatchers.IO) {
    withTimeout(AUTH_TIMEOUT_MS) {
      val uid = signInTestUser(email)
      val user = checkNotNull(auth.currentUser) { "User auth missing after sign-in" }
      val url = java.net.URL("http://$EMULATOR_HOST:$AUTH_PORT/identitytoolkit.googleapis.com/v1/accounts:update?key=fake-api-key-for-emulator")
      val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
        requestMethod = "POST"
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty("Authorization", "Bearer owner")
      }
      val body = """{"localId":"$uid","emailVerified":true}"""
      conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
      val status = conn.responseCode
      conn.disconnect()
      check(status in 200..299) { "Failed to verify emulator user email ($email): HTTP $status" }
      user.reload().await()
      user.getIdToken(true).await()
      uid
    }
  }

  private companion object {
    const val EMULATOR_HOST = "127.0.0.1"
    const val FIRESTORE_PORT = 8085
    const val AUTH_PORT = 9099
    const val PROJECT_ID = "demo-no-project"
    const val DEFAULT_PASSWORD = "password123"
    const val AUTH_TIMEOUT_MS = 5000L
  }
}
