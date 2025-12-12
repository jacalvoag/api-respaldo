package com.sylvara.application.routes

import com.sylvara.application.services.ProjectService
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Routing.homeRoutes(projectService: ProjectService) {
    route("/home") {

        // GET: Obtener estadísticas del home (general, sin filtrar)
        get {
            try {
                val stats = projectService.getHomeStats()
                call.respond(HttpStatusCode.OK, stats)
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    mapOf("error" to "Error al obtener estadísticas: ${e.message}")
                )
            }
        }

        // GET: Obtener estadísticas del home por usuario
        get("/{userId}") {
            val userId = call.parameters["userId"]?.toIntOrNull()

            if (userId == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "userId inválido"))
                return@get
            }

            try {
                val stats = projectService.getHomeStatsByUser(userId)
                call.respond(HttpStatusCode.OK, stats)
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    mapOf("error" to "Error al obtener estadísticas: ${e.message}")
                )
            }
        }

        get("/{userId}/notifications") {
            val userId = call.parameters["userId"]?.toIntOrNull()

            if (userId == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "userId inválido"))
                return@get
            }

            try {
                val notifications = projectService.getUserNotifications(userId)
                call.respond(HttpStatusCode.OK, mapOf(
                    "notifications" to notifications,
                    "total" to notifications.size,
                    "unread" to notifications.count { !it.read }
                ))
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    mapOf("error" to "Error al obtener notificaciones: ${e.message}")
                )
            }
        }

        get("/{userId}/notifications/unread") {
            val userId = call.parameters["userId"]?.toIntOrNull()

            if (userId == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "userId inválido"))
                return@get
            }

            try {
                val unread = projectService.getUnreadNotifications(userId)
                call.respond(HttpStatusCode.OK, mapOf(
                    "notifications" to unread,
                    "count" to unread.size
                ))
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    mapOf("error" to "Error: ${e.message}")
                )
            }
        }

        post("/{userId}/notifications/read-all") {
            val userId = call.parameters["userId"]?.toIntOrNull()

            if (userId == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "userId inválido"))
                return@post
            }

            try {
                projectService.markAllAsRead(userId)
                call.respond(HttpStatusCode.OK, mapOf("message" to "Notificaciones marcadas como leídas"))
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    mapOf("error" to "Error: ${e.message}")
                )
            }
        }

        delete("/{userId}/notifications") {
            val userId = call.parameters["userId"]?.toIntOrNull()

            if (userId == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "userId inválido"))
                return@delete
            }

            try {
                projectService.clearNotifications(userId)
                call.respond(HttpStatusCode.OK, mapOf("message" to "Notificaciones eliminadas"))
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    mapOf("error" to "Error: ${e.message}")
                )
            }
        }
    }
}