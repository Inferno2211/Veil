package app.secureshare.crypto

import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.AesGcmParameters
import com.google.crypto.tink.hybrid.HpkeParameters
import com.google.crypto.tink.hybrid.HybridConfig
import com.google.crypto.tink.signature.Ed25519Parameters
import com.google.crypto.tink.signature.SignatureConfig

/** Algorithm suite 0x01. See docs/WIRE_FORMAT.md section 1. */
object Suite1 {
    const val ID: Int = 0x01
    const val X25519_PUBLIC_LEN = 32
    const val ED25519_PUBLIC_LEN = 32
    const val ED25519_SIG_LEN = 64
    const val DATA_KEY_LEN = 32
    /** HPKE enc (32) + AES-256-GCM ciphertext of the 32-byte data key (32) + tag (16). */
    const val WRAPPED_KEY_LEN = 80
    const val GCM_IV_LEN = 12
    const val GCM_TAG_LEN = 16

    val hpke: HpkeParameters = HpkeParameters.builder()
        .setKemId(HpkeParameters.KemId.DHKEM_X25519_HKDF_SHA256)
        .setKdfId(HpkeParameters.KdfId.HKDF_SHA256)
        .setAeadId(HpkeParameters.AeadId.AES_256_GCM)
        .setVariant(HpkeParameters.Variant.NO_PREFIX)
        .build()

    val ed25519: Ed25519Parameters = Ed25519Parameters.create(Ed25519Parameters.Variant.NO_PREFIX)

    val aesGcm256: AesGcmParameters = AesGcmParameters.builder()
        .setKeySizeBytes(DATA_KEY_LEN).setIvSizeBytes(GCM_IV_LEN).setTagSizeBytes(GCM_TAG_LEN)
        .setVariant(AesGcmParameters.Variant.NO_PREFIX)
        .build()

    @Volatile private var registered = false

    fun register() {
        if (registered) return
        synchronized(this) {
            if (!registered) {
                AeadConfig.register(); HybridConfig.register(); SignatureConfig.register()
                registered = true
            }
        }
    }
}
