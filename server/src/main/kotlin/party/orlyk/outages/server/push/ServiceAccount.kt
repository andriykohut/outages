package party.orlyk.outages.server.push

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import party.orlyk.outages.core.api.ApiJson
import java.io.File

/**
 * The fields of a Google service-account key file that the FCM sender needs. [privateKey] is the
 * PKCS#8 RSA key in PEM form and [tokenUri] is the OAuth endpoint that exchanges a signed JWT for an
 * access token.
 */
@Serializable
data class ServiceAccount(
    @SerialName("project_id") val projectId: String,
    @SerialName("client_email") val clientEmail: String,
    @SerialName("private_key") val privateKey: String,
    @SerialName("token_uri") val tokenUri: String,
) {
    // The generated toString would print the private key into any log line that mentions the account.
    override fun toString() = "ServiceAccount(projectId=$projectId, clientEmail=$clientEmail)"

    companion object {
        /**
         * Reads the key file at [path], ignoring the fields this class does not model.
         *
         * @throws java.io.IOException if the file cannot be read.
         * @throws IllegalArgumentException if it is not JSON or lacks one of the four fields. Its message
         * names only [path] and it has no cause, because the serialization error quotes the part of the
         * file around the fault, which can be the private key.
         */
        fun load(path: String): ServiceAccount {
            val text = File(path).readText()
            try {
                return ApiJson.json.decodeFromString(serializer(), text)
            } catch (_: IllegalArgumentException) {
                // SerializationException is an IllegalArgumentException.
                throw IllegalArgumentException("$path is not a valid service-account key file")
            }
        }
    }
}
