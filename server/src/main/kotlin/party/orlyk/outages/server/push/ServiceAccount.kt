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
         * @throws IllegalArgumentException if it is not JSON or lacks one of the four fields.
         */
        fun load(path: String): ServiceAccount = ApiJson.json.decodeFromString(serializer(), File(path).readText())
    }
}
