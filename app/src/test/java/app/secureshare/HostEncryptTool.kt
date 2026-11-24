package app.secureshare

import app.secureshare.crypto.Envelope
import app.secureshare.crypto.InnerPayload
import app.secureshare.crypto.PrivateIdentity
import app.secureshare.crypto.PublicIdentity
import app.secureshare.crypto.Suite1
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.TinkProtoKeysetFormat
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Developer tool for device testing (not a real test): encrypts a file on the host to a device's
 * public identity, signed by the golden DUMMY "alice" key. Skipped unless SS_TOOL_IN is set.
 *
 *   SS_TOOL_RECIPIENT=<path to .sscontact> SS_TOOL_IN=<file> SS_TOOL_OUT=<out.ssenc> \
 *     gradlew testDebugUnitTest --tests '*HostEncryptTool*'
 *
 * Then import alice's identity (golden/v1/README.txt) on the device and open the .ssenc.
 */
class HostEncryptTool {
    @Test
    fun encryptForDevice() {
        val input = System.getenv("SS_TOOL_IN")
        assumeTrue(input != null)
        Suite1.register()
        val dir = File("src/test/resources/golden/v1")
        fun h(k: String) = TinkProtoKeysetFormat.parseKeyset(
            File(dir, "alice.$k.keyset").readBytes(), InsecureSecretKeyAccess.get(), RegistryConfiguration.get(),
        )
        val alice = PrivateIdentity(h("hpke"), h("sig"), h("data"))
        val recipient = PublicIdentity.importValidated(File(System.getenv("SS_TOOL_RECIPIENT")!!).readText())
        val f = File(input!!)
        val tampered = System.getenv("SS_TOOL_TAMPER") == "1"
        var c = Envelope.encrypt(alice, listOf(recipient), InnerPayload(f.name, System.getenv("SS_TOOL_MIME") ?: "image/png", f.readBytes()))
        if (tampered) c = c.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
        File(System.getenv("SS_TOOL_OUT")!!).writeBytes(c)
    }
}
