package app.secureshare.crypto

import com.google.crypto.tink.Aead
import com.google.crypto.tink.HybridDecrypt
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.PublicKeySign
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.hybrid.HpkePublicKey
import com.google.crypto.tink.signature.Ed25519PublicKey

/**
 * Unlocked local identity, held in memory only while the app is unlocked. Private keys live
 * inside Tink [KeysetHandle]s; dropping this object (on lock) releases the references. The JVM
 * gives no guarantee that the memory is wiped.
 */
class PrivateIdentity(
    val hpkeKeyset: KeysetHandle,
    val signKeyset: KeysetHandle,
    /** Local symmetric keyset for app-private files (contacts database). */
    val dataKeyset: KeysetHandle,
) {
    val public: PublicIdentity

    init {
        Suite1.register()
        val enc = hpkeKeyset.publicKeysetHandle.primary.key as HpkePublicKey
        val sig = signKeyset.publicKeysetHandle.primary.key as Ed25519PublicKey
        require(enc.parameters == Suite1.hpke && sig.parameters == Suite1.ed25519) { "unexpected key parameters" }
        public = PublicIdentity.fromKeys(enc.publicKeyBytes.toByteArray(), sig.publicKeyBytes.toByteArray())
    }

    val hybridDecrypt: HybridDecrypt by lazy { hpkeKeyset.getPrimitive(RegistryConfiguration.get(), HybridDecrypt::class.java) }
    val signer: PublicKeySign by lazy { signKeyset.getPrimitive(RegistryConfiguration.get(), PublicKeySign::class.java) }
    val dataAead: Aead by lazy { dataKeyset.getPrimitive(RegistryConfiguration.get(), Aead::class.java) }

    companion object {
        fun generate(): PrivateIdentity {
            Suite1.register()
            return PrivateIdentity(
                KeysetHandle.generateNew(Suite1.hpke, RegistryConfiguration.get()),
                KeysetHandle.generateNew(Suite1.ed25519, RegistryConfiguration.get()),
                KeysetHandle.generateNew(Suite1.aesGcm256, RegistryConfiguration.get()),
            )
        }
    }
}
