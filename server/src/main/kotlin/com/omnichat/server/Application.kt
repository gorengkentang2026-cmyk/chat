package com.omnichat.server

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.seconds

@Serializable
data class HealthResponse(
    val status: String,
    val activeConnections: Int,
)

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    embeddedServer(Netty, port = port, host = "0.0.0.0") {
        configureServer()
    }.start(wait = true)
}

fun Application.configureServer(roomManager: ChatRoomManager = ChatRoomManager()) {
    val json = Json { ignoreUnknownKeys = true }

    install(ContentNegotiation) {
        json(json)
    }
    install(CORS) {
        anyHost()
        allowMethod(HttpMethod.Get)
        allowMethod(HttpMethod.Post)
        allowHeader(HttpHeaders.ContentType)
    }
    install(WebSockets) {
        pingPeriod = 15.seconds
        timeout = 30.seconds
        maxFrameSize = Long.MAX_VALUE
        masking = false
    }

    routing {
        get("/health") {
            call.respond(
                HealthResponse(
                    status = "ok",
                    activeConnections = roomManager.totalConnections,
                ),
            )
        }

        webSocket("/ws/chat") {
            val roomId = call.request.queryParameters["roomId"]?.ifBlank { null } ?: "global"
            val userId = call.request.queryParameters["userId"]?.ifBlank { null }
                ?: "user-${System.currentTimeMillis()}"
            val userName = call.request.queryParameters["userName"]?.ifBlank { null } ?: userId

            val client = ConnectedClient(
                userId = userId,
                userName = userName,
                roomId = roomId,
                session = this,
            )
            roomManager.join(client)

            try {
                for (frame in incoming) {
                    if (frame is Frame.Text) {
                        val packet = runCatching {
                            json.decodeFromString<WirePacket>(frame.readText())
                        }.getOrNull() ?: continue

                        when (packet.type) {
                            "message" -> packet.message?.let { msg ->
                                roomManager.broadcastMessage(client, msg)
                            }
                            "ping" -> roomManager.sendPong(client)
                        }
                    }
                }
            } finally {
                roomManager.leave(client)
            }
        }
    }
}
