package com.example.data.firestore

import android.util.Log
import com.example.BuildConfig
import com.example.util.SecurityUtils
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException
import org.json.JSONArray
import org.json.JSONObject

enum class OperationType(val value: String) {
  CREATE("create"),
  UPDATE("update"),
  DELETE("delete"),
  LIST("list"),
  GET("get"),
  WRITE("write"),
}

fun findFirestoreException(throwable: Throwable?): FirebaseFirestoreException? {
  return generateSequence(throwable) { it.cause }
    .filterIsInstance<FirebaseFirestoreException>()
    .firstOrNull()
}

fun handleFirestoreError(exception: Throwable, operationType: OperationType, path: String?): String {
  val auth = FirebaseAuth.getInstance()
  val currentUser = auth.currentUser
  val firestoreEx = findFirestoreException(exception)

  val providerInfoList = currentUser?.providerData?.map { provider ->
    JSONObject().apply {
      put("providerId", provider.providerId)
      if (BuildConfig.DEBUG) {
        put("email", SecurityUtils.redactEmail(provider.email))
      }
    }
  } ?: emptyList()

  val authInfoJson = JSONObject().apply {
    put("userId", currentUser?.uid)
    put("email", SecurityUtils.redactEmail(currentUser?.email))
    put("emailVerified", currentUser?.isEmailVerified)
    put("tenantId", currentUser?.tenantId)
    put("providerInfo", JSONArray(providerInfoList))
  }

  val errorInfoJson = JSONObject().apply {
    put("code", firestoreEx?.code?.name ?: "NON_FIRESTORE")
    put("error", firestoreEx?.message ?: exception.message ?: exception.toString())
    put("operationType", operationType.value)
    put("path", path)
    put("authInfo", authInfoJson)
  }

  val jsonString = errorInfoJson.toString()
  if (BuildConfig.DEBUG) {
    Log.e("FirestoreError", "Firestore Error: $jsonString", exception)
  } else {
    Log.e("FirestoreError", "Firestore Error (${firestoreEx?.code?.name ?: "ERR"}) on ${operationType.value} ${path ?: "unknown"}")
  }
  return jsonString
}
