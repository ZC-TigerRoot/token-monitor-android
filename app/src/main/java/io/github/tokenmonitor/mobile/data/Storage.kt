package io.github.tokenmonitor.mobile.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import io.github.tokenmonitor.mobile.model.Saved
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal interface Storage {
    fun read(): Saved
    fun write(value: Saved)
    fun clear()
}

internal class Vault(context: Context) : Storage {
    private val file = SealedFile(context, "monitor", Saved.serializer())
    override fun read() = file.read() ?: Saved()
    override fun write(value: Saved) = file.write(value)
    override fun clear() = file.delete()
}

/** A separate, small file for the widget process avoids loading history or credentials on exposure. */
internal class SealedFile<T>(context: Context, private val name: String, private val codec: KSerializer<T>) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "$name.bin"))
    private val alias = "tokenmonitor.$name.v1"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        return generator.generateKey()
    }

    fun read(): T? {
        // On older Android versions a pending AtomicFile backup is restored by openRead().
        val data = try {
            file.readFully()
        } catch (e: FileNotFoundException) {
            if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) throw e
            return null
        }
        check(data.size >= IV_SIZE + 16)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, data, 0, IV_SIZE))
        cipher.updateAAD(alias.toByteArray())
        val bytes = cipher.doFinal(data, IV_SIZE, data.size - IV_SIZE)
        return json.decodeFromString(codec, bytes.decodeToString())
    }

    fun write(value: T) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        check(cipher.iv.size == IV_SIZE)
        cipher.updateAAD(alias.toByteArray())
        val encrypted = cipher.doFinal(json.encodeToString(codec, value).encodeToByteArray())
        val output = file.startWrite()
        try {
            output.write(cipher.iv)
            output.write(encrypted)
            file.finishWrite(output)
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
    }

    fun delete() {
        file.delete()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }

    private companion object { const val IV_SIZE = 12 }
}
