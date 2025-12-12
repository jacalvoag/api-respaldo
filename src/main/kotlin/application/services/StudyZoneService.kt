package com.sylvara.application.services

import com.sylvara.domain.models.*
import com.sylvara.domain.ports.SpeciesZoneRepository
import com.sylvara.domain.ports.StudyZoneRepository
import io.ktor.server.plugins.*
import kotlin.math.ln
import kotlin.math.max

class StudyZoneService(
    private val studyZoneRepository: StudyZoneRepository,
    private val speciesZoneRepository: SpeciesZoneRepository
) {

    private val biodiversityCache = mutableMapOf<Int, Pair<BiodiversityIndices, Long>>()
    private val cacheExpirationMs = 300_000L
    private var cacheHits = 0
    private var cacheMisses = 0

    suspend fun getStudyZoneDetailsWithCache(zoneId: Int): StudyZoneDetails {
        val zone = studyZoneRepository.findById(zoneId)
            ?: throw NotFoundException("Zona de estudio con ID $zoneId no encontrada")

        val cachedData = biodiversityCache[zoneId]
        val currentTime = System.currentTimeMillis()

        val indices = if (cachedData != null && (currentTime - cachedData.second) < cacheExpirationMs) {
            cacheHits++
            cachedData.first
        } else {
            cacheMisses++
            val calculated = calculateBiodiversityIndices(zoneId)
            biodiversityCache[zoneId] = Pair(calculated, currentTime)
            calculated
        }

        return StudyZoneDetails(
            studyZoneId = zone.studyZoneId,
            projectId = zone.projectId,
            studyZoneName = zone.studyZoneName,
            studyZoneDescription = zone.studyZoneDescription,
            squareArea = zone.squareArea,
            createdAt = zone.createdAt,
            biodiversityIndices = indices
        )
    }

    fun invalidateCache(zoneId: Int) {
        biodiversityCache.remove(zoneId)
    }

    fun invalidateProjectCache(projectId: Int, zones: List<StudyZone>) {
        zones.forEach { zone ->
            biodiversityCache.remove(zone.studyZoneId)
        }
    }

    fun getCacheStats(): Map<String, Any> {
        val currentTime = System.currentTimeMillis()
        val validEntries = biodiversityCache.count { (_, data) ->
            (currentTime - data.second) < cacheExpirationMs
        }

        val totalRequests = cacheHits + cacheMisses
        val hitRate = if (totalRequests > 0) {
            (cacheHits.toDouble() / totalRequests) * 100
        } else 0.0

        return mapOf(
            "totalCachedZones" to biodiversityCache.size,
            "validEntries" to validEntries,
            "expiredEntries" to (biodiversityCache.size - validEntries),
            "cacheHits" to cacheHits,
            "cacheMisses" to cacheMisses,
            "hitRate" to "%.2f%%".format(hitRate),
            "expirationTimeMs" to cacheExpirationMs
        )
    }

    fun getCachedZones(): Map<Int, BiodiversityIndices> {
        val currentTime = System.currentTimeMillis()
        return biodiversityCache
            .filter { (_, data) -> (currentTime - data.second) < cacheExpirationMs }
            .mapValues { it.value.first }
    }

    fun clearCache() {
        biodiversityCache.clear()
    }

    fun resetCacheStats() {
        cacheHits = 0
        cacheMisses = 0
    }

    suspend fun createStudyZone(studyZone: StudyZone): StudyZone {
        if (studyZone.studyZoneName.isBlank()) {
            throw IllegalArgumentException("El nombre de la zona es obligatorio.")
        }
        if (studyZone.squareArea <= 0) {
            throw IllegalArgumentException("El área debe ser mayor a 0.")
        }
        return studyZoneRepository.save(studyZone)
    }

    suspend fun getAllStudyZones(): List<StudyZone> {
        return studyZoneRepository.findAll()
    }

    suspend fun getStudyZoneById(id: Int): StudyZone {
        return studyZoneRepository.findById(id)
            ?: throw NotFoundException("Zona de estudio con ID $id no encontrada")
    }

    suspend fun getStudyZonesByProjectId(projectId: Int): List<StudyZone> {
        return studyZoneRepository.findByProjectId(projectId)
    }

    suspend fun updateStudyZone(id: Int, studyZone: StudyZone): StudyZone {
        val existingZone = studyZoneRepository.findById(id)
            ?: throw NotFoundException("Zona de estudio con ID $id no encontrada")

        val zoneToUpdate = studyZone.copy(studyZoneId = id)
        return studyZoneRepository.update(zoneToUpdate)
    }

    suspend fun deleteStudyZone(id: Int) {
        val exists = studyZoneRepository.findById(id) != null
        if (!exists) {
            throw NotFoundException("Zona de estudio con ID $id no existe")
        }
        studyZoneRepository.delete(id)
    }

    suspend fun getStudyZoneDetails(zoneId: Int): StudyZoneDetails {
        val zone = studyZoneRepository.findById(zoneId)
            ?: throw NotFoundException("Zona de estudio con ID $zoneId no encontrada")

        val indices = calculateBiodiversityIndices(zoneId)

        return StudyZoneDetails(
            studyZoneId = zone.studyZoneId,
            projectId = zone.projectId,
            studyZoneName = zone.studyZoneName,
            studyZoneDescription = zone.studyZoneDescription,
            squareArea = zone.squareArea,
            createdAt = zone.createdAt,
            biodiversityIndices = indices
        )
    }

    suspend fun buildProjectHierarchyTree(
        projectId: Int,
        projectName: String,
        speciesRepository: com.sylvara.domain.ports.SpeciesRepository
    ): ProjectHierarchy {
        val projectNode = HierarchyNode(
            id = projectId,
            name = projectName,
            type = NodeType.PROJECT
        )

        val zones = studyZoneRepository.findByProjectId(projectId)

        zones.forEach { zone ->
            val zoneNode = HierarchyNode(
                id = zone.studyZoneId,
                name = zone.studyZoneName,
                type = NodeType.STUDY_ZONE,
                metadata = mapOf(
                    "area" to zone.squareArea.toString(),
                    "description" to (zone.studyZoneDescription ?: "")
                )
            )

            val speciesZones = speciesZoneRepository.findByStudyZoneId(zone.studyZoneId)

            speciesZones.forEach { sz ->
                val species = speciesRepository.findById(sz.speciesId)
                if (species != null) {
                    val speciesNode = HierarchyNode(
                        id = species.speciesId,
                        name = species.speciesName,
                        type = NodeType.SPECIES,
                        metadata = mapOf(
                            "individualCount" to (sz.individualCount?.toString() ?: "0"),
                            "samplingUnit" to (sz.samplingUnit ?: ""),
                            "heightStratum" to (sz.heightStratum ?: "")
                        )
                    )
                    zoneNode.children.add(speciesNode)
                }
            }

            projectNode.children.add(zoneNode)
        }

        val totalNodes = countNodes(projectNode)
        val maxDepth = calculateMaxDepth(projectNode)

        return ProjectHierarchy(
            root = projectNode,
            totalNodes = totalNodes,
            maxDepth = maxDepth
        )
    }

    private fun countNodes(node: HierarchyNode): Int {
        var count = 1
        node.children.forEach { child ->
            count += countNodes(child)
        }
        return count
    }

    private fun calculateMaxDepth(node: HierarchyNode, currentDepth: Int = 0): Int {
        if (node.children.isEmpty()) {
            return currentDepth
        }
        return node.children.maxOf { calculateMaxDepth(it, currentDepth + 1) }
    }

    fun searchInHierarchy(root: HierarchyNode, searchTerm: String): List<HierarchyNode> {
        val results = mutableListOf<HierarchyNode>()

        if (root.name.contains(searchTerm, ignoreCase = true)) {
            results.add(root)
        }

        root.children.forEach { child ->
            results.addAll(searchInHierarchy(child, searchTerm))
        }

        return results
    }

    fun getNodesByType(root: HierarchyNode, type: NodeType): List<HierarchyNode> {
        val results = mutableListOf<HierarchyNode>()

        if (root.type == type) {
            results.add(root)
        }

        root.children.forEach { child ->
            results.addAll(getNodesByType(child, type))
        }

        return results
    }

    fun getPathToNode(root: HierarchyNode, targetId: Int, targetType: NodeType): List<HierarchyNode>? {
        if (root.id == targetId && root.type == targetType) {
            return listOf(root)
        }

        for (child in root.children) {
            val path = getPathToNode(child, targetId, targetType)
            if (path != null) {
                return listOf(root) + path
            }
        }

        return null
    }

    private suspend fun calculateBiodiversityIndices(zoneId: Int): BiodiversityIndices {
        val speciesInZone = speciesZoneRepository.findByStudyZoneId(zoneId)

        if (speciesInZone.isEmpty()) {
            return BiodiversityIndices(
                shannonWiener = null,
                simpson = null,
                margalef = null,
                pielou = null
            )
        }

        val individualCounts = speciesInZone.mapNotNull { it.individualCount }
        if (individualCounts.isEmpty()) {
            return BiodiversityIndices(null, null, null, null)
        }

        val totalIndividuals = individualCounts.sum().toDouble()
        val numberOfSpecies = speciesInZone.size.toDouble()

        val shannonWiener = calculateShannonWiener(individualCounts, totalIndividuals)
        val simpson = calculateSimpson(individualCounts, totalIndividuals)

        val margalef = if (totalIndividuals > 1) {
            (numberOfSpecies - 1) / ln(totalIndividuals)
        } else null

        val pielou = if (numberOfSpecies > 1 && shannonWiener != null) {
            shannonWiener / ln(numberOfSpecies)
        } else null

        return BiodiversityIndices(
            shannonWiener = shannonWiener,
            simpson = simpson,
            margalef = margalef,
            pielou = pielou
        )
    }

    private fun calculateShannonWiener(counts: List<Int>, total: Double): Double? {
        if (total == 0.0) return null

        return -counts.sumOf { count ->
            val proportion = count / total
            if (proportion > 0) proportion * ln(proportion) else 0.0
        }
    }

    private fun calculateSimpson(counts: List<Int>, total: Double): Double? {
        if (total == 0.0) return null

        val sumSquares = counts.sumOf { count ->
            val proportion = count / total
            proportion * proportion
        }

        return 1 - sumSquares
    }
}