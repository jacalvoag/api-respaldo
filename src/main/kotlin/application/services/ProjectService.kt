package com.sylvara.application.services

import com.sylvara.domain.models.*
import com.sylvara.domain.ports.ProjectRepository
import com.sylvara.domain.ports.StudyZoneRepository
import io.ktor.server.plugins.*
import java.util.*
import java.util.concurrent.ConcurrentLinkedQueue

data class ProjectNotification(
    val notificationId: String = UUID.randomUUID().toString(),
    val projectId: Int,
    val userId: Int,
    val type: NotificationType,
    val message: String,
    val timestamp: Long = System.currentTimeMillis(),
    val read: Boolean = false
)

enum class NotificationType {
    PROJECT_CREATED,
    PROJECT_UPDATED,
    PROJECT_DELETED,
    ZONE_ADDED,
    ANALYSIS_READY
}

class ProjectService(
    private val projectRepository: ProjectRepository,
    private val studyZoneRepository: StudyZoneRepository
) {
    private val notificationQueues = mutableMapOf<Int, ConcurrentLinkedQueue<ProjectNotification>>()

    private fun enqueueNotification(userId: Int, notification: ProjectNotification) {
        val queue = notificationQueues.getOrPut(userId) { ConcurrentLinkedQueue() }
        queue.offer(notification)

        while (queue.size > 50) {
            queue.poll()
        }
    }

    suspend fun createProject(project: Project): Project {
        if (project.projectName.isBlank()) {
            throw IllegalArgumentException("El nombre del proyecto es obligatorio.")
        }
        val saved = projectRepository.save(project)

        enqueueNotification(
            saved.userId,
            ProjectNotification(
                projectId = saved.projectId,
                userId = saved.userId,
                type = NotificationType.PROJECT_CREATED,
                message = "Proyecto '${saved.projectName}' creado exitosamente"
            )
        )

        return saved
    }

    suspend fun getAllProjects(): List<Project> {
        return projectRepository.findAll()
    }

    suspend fun getProjectById(id: Int): Project {
        return projectRepository.findById(id)
            ?: throw NotFoundException("Proyecto con ID $id no encontrado")
    }

    suspend fun getProjectsByUserId(userId: Int): List<Project> {
        return projectRepository.findByUserId(userId)
    }

    suspend fun updateProject(id: Int, project: Project): Project {
        val existingProject = projectRepository.findById(id)
            ?: throw NotFoundException("Proyecto con ID $id no encontrado")

        val projectToUpdate = project.copy(projectId = id)
        val updated = projectRepository.update(projectToUpdate)

        enqueueNotification(
            updated.userId,
            ProjectNotification(
                projectId = updated.projectId,
                userId = updated.userId,
                type = NotificationType.PROJECT_UPDATED,
                message = "Proyecto '${updated.projectName}' actualizado"
            )
        )

        return updated
    }

    suspend fun deleteProject(id: Int) {
        val project = projectRepository.findById(id)
        if (project == null) {
            throw NotFoundException("Proyecto con ID $id no existe")
        }

        enqueueNotification(
            project.userId,
            ProjectNotification(
                projectId = project.projectId,
                userId = project.userId,
                type = NotificationType.PROJECT_DELETED,
                message = "Proyecto '${project.projectName}' eliminado"
            )
        )

        projectRepository.delete(id)
    }

    fun getUserNotifications(userId: Int): List<ProjectNotification> {
        val queue = notificationQueues[userId] ?: return emptyList()
        return queue.toList()
    }

    fun getUnreadNotifications(userId: Int): List<ProjectNotification> {
        val queue = notificationQueues[userId] ?: return emptyList()
        return queue.filter { !it.read }
    }

    fun pollNotification(userId: Int): ProjectNotification? {
        val queue = notificationQueues[userId] ?: return null
        return queue.poll()
    }

    fun markAllAsRead(userId: Int) {
        val queue = notificationQueues[userId] ?: return
        val updatedQueue = ConcurrentLinkedQueue<ProjectNotification>()
        queue.forEach { notification ->
            updatedQueue.offer(notification.copy(read = true))
        }
        notificationQueues[userId] = updatedQueue
    }

    fun clearNotifications(userId: Int) {
        notificationQueues[userId]?.clear()
    }

    suspend fun getHomeStats(): HomeStats {
        val activeProjects = projectRepository.findActiveProjects()

        val activeProjectsInfo = activeProjects.map { project ->
            val studyZones = studyZoneRepository.findByProjectId(project.projectId)
            ActiveProjectInfo(
                projectName = project.projectName,
                projectStatus = project.projectStatus,
                totalStudyZones = studyZones.size
            )
        }

        return HomeStats(
            activeProjects = activeProjectsInfo,
            totalProjects = projectRepository.countAll(),
            monthlyProjects = projectRepository.countThisMonth()
        )
    }

    suspend fun getHomeStatsByUser(userId: Int): UserHomeStats {
        val userProjects = projectRepository.findByUserId(userId)
        val totalProjects = userProjects.size
        val activeProjects = userProjects.filter { it.projectStatus == "activo" }

        var totalStudyZones = 0
        userProjects.forEach { project ->
            val zones = studyZoneRepository.findByProjectId(project.projectId)
            totalStudyZones += zones.size
        }

        val activeProjectsInfo = activeProjects.map { project ->
            val zones = studyZoneRepository.findByProjectId(project.projectId)
            UserActiveProjectInfo(
                projectName = project.projectName,
                projectStatus = project.projectStatus,
                totalStudyZones = zones.size
            )
        }

        return UserHomeStats(
            totalProjects = totalProjects,
            monthlyProjects = 0,
            totalAnalysis = totalStudyZones,
            analysisThisMonth = 0,
            activeProjects = activeProjectsInfo
        )
    }

    suspend fun getProjectDetails(projectId: Int): ProjectDetails {
        val project = projectRepository.findById(projectId)
            ?: throw NotFoundException("Proyecto con ID $projectId no encontrado")

        val studyZones = studyZoneRepository.findByProjectId(projectId)

        val studyZonesInfo = studyZones.map { zone ->
            StudyZoneInfo(
                studyZoneId = zone.studyZoneId,
                studyZoneName = zone.studyZoneName,
                squareArea = zone.squareArea
            )
        }

        return ProjectDetails(
            projectId = project.projectId,
            projectName = project.projectName,
            projectDescription = project.projectDescription,
            projectStatus = project.projectStatus,
            createdAt = project.createdAt,
            studyZones = studyZonesInfo
        )
    }

    suspend fun updateProjectBasicInfo(id: Int, name: String, description: String?): Project {
        val existingProject = projectRepository.findById(id)
            ?: throw NotFoundException("Proyecto con ID $id no encontrado")

        if (name.isBlank()) {
            throw IllegalArgumentException("El nombre del proyecto no puede estar vacío")
        }

        val projectToUpdate = existingProject.copy(
            projectName = name,
            projectDescription = description
        )

        return projectRepository.update(projectToUpdate)
    }
}