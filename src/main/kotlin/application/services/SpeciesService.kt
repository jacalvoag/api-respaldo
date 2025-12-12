package com.sylvara.application.services

import com.sylvara.domain.models.*
import com.sylvara.domain.ports.FunctionalTypeRepository
import com.sylvara.domain.ports.SpeciesRepository
import com.sylvara.domain.ports.SpeciesZoneRepository
import io.ktor.server.plugins.*
import java.util.*

data class SpeciesSnapshot(
    val species: Species,
    val timestamp: Long = System.currentTimeMillis(),
    val operation: String
)

class SpeciesService(
    private val speciesRepository: SpeciesRepository,
    private val speciesZoneRepository: SpeciesZoneRepository,
    private val functionalTypeRepository: FunctionalTypeRepository
) {
    private val versionHistory = mutableMapOf<Int, Stack<SpeciesSnapshot>>()
    private val maxHistorySize = 10
    private val uniqueSpeciesNames = mutableMapOf<Int, MutableSet<String>>()

    fun getSpeciesRepository(): SpeciesRepository = speciesRepository

    private fun pushToHistory(speciesId: Int, species: Species, operation: String) {
        val stack = versionHistory.getOrPut(speciesId) { Stack() }

        if (stack.size >= maxHistorySize) {
            val temp = mutableListOf<SpeciesSnapshot>()
            repeat(maxHistorySize - 1) {
                if (stack.isNotEmpty()) temp.add(stack.pop())
            }
            stack.clear()
            temp.reversed().forEach { stack.push(it) }
        }

        stack.push(SpeciesSnapshot(species, operation = operation))
    }

    suspend fun createSpecies(species: Species): Species {
        if (species.speciesName.isBlank()) {
            throw IllegalArgumentException("El nombre de la especie es obligatorio.")
        }
        val saved = speciesRepository.save(species)
        pushToHistory(saved.speciesId, saved, "CREATE")
        return saved
    }

    suspend fun getAllSpecies(): List<Species> {
        return speciesRepository.findAll()
    }

    suspend fun getSpeciesById(id: Int): Species {
        return speciesRepository.findById(id)
            ?: throw NotFoundException("Especie con ID $id no encontrada")
    }

    suspend fun getSpeciesByProjectId(projectId: Int): List<Species> {
        return speciesRepository.findByProjectId(projectId)
    }

    suspend fun updateSpecies(id: Int, species: Species): Species {
        val existing = speciesRepository.findById(id)
            ?: throw NotFoundException("Especie con ID $id no encontrada")

        pushToHistory(id, existing, "UPDATE")

        val speciesToUpdate = species.copy(speciesId = id)
        return speciesRepository.update(speciesToUpdate)
    }

    suspend fun deleteSpecies(id: Int) {
        val exists = speciesRepository.findById(id)
        if (exists == null) {
            throw NotFoundException("Especie con ID $id no existe")
        }

        pushToHistory(id, exists, "DELETE")

        val speciesZones = speciesZoneRepository.findBySpeciesId(id)
        speciesZones.forEach { speciesZone ->
            speciesZoneRepository.delete(speciesZone.speciesZoneId)
        }

        speciesRepository.delete(id)
    }

    suspend fun undoLastChange(speciesId: Int): Species {
        val stack = versionHistory[speciesId]
        if (stack == null || stack.isEmpty()) {
            throw NotFoundException("No hay cambios previos para deshacer")
        }

        val snapshot = stack.pop()

        if (snapshot.operation == "DELETE") {
            return speciesRepository.save(snapshot.species)
        }

        return speciesRepository.update(snapshot.species)
    }

    suspend fun getVersionHistory(speciesId: Int): List<SpeciesSnapshot> {
        val stack = versionHistory[speciesId] ?: return emptyList()
        return stack.toList().reversed()
    }

    suspend fun clearHistory(speciesId: Int) {
        versionHistory.remove(speciesId)
    }

    suspend fun createCompleteSpecies(request: CreateSpeciesRequest): Pair<Species, SpeciesZone> {
        val functionalType = functionalTypeRepository.findById(request.functionalTypeId)
            ?: throw NotFoundException("Tipo funcional con ID ${request.functionalTypeId} no encontrado")

        val newSpecies = Species(
            projectId = request.projectId,
            speciesName = request.speciesName,
            speciesPhoto = request.speciesPhoto,
            functionalTypeId = request.functionalTypeId
        )
        val savedSpecies = speciesRepository.save(newSpecies)
        pushToHistory(savedSpecies.speciesId, savedSpecies, "CREATE_COMPLETE")

        val speciesZone = SpeciesZone(
            speciesId = savedSpecies.speciesId,
            studyZoneId = request.studyZoneId,
            samplingUnit = request.samplingUnit,
            individualCount = request.individualCount,
            heightStratum = request.heightStratum
        )
        val savedZone = speciesZoneRepository.save(speciesZone)

        return Pair(savedSpecies, savedZone)
    }

    suspend fun getSpeciesDetailsByZone(studyZoneId: Int): List<SpeciesDetail> {
        val speciesZones = speciesZoneRepository.findByStudyZoneId(studyZoneId)

        return speciesZones.map { sz ->
            val species = speciesRepository.findById(sz.speciesId)
                ?: throw NotFoundException("Especie con ID ${sz.speciesId} no encontrada")

            val functionalType = functionalTypeRepository.findById(species.functionalTypeId)
                ?: throw NotFoundException("Tipo funcional no encontrado")

            SpeciesDetail(
                speciesId = species.speciesId,
                speciesName = species.speciesName,
                speciesPhoto = species.speciesPhoto,
                functionalTypeName = functionalType.functionalTypeName,
                samplingUnit = sz.samplingUnit,
                individualCount = sz.individualCount,
                heightStratum = sz.heightStratum
            )
        }
    }

    suspend fun updateCompleteSpecies(
        speciesId: Int,
        studyZoneId: Int,
        request: UpdateSpeciesRequest
    ): Pair<Species, SpeciesZone> {
        val existingSpecies = speciesRepository.findById(speciesId)
            ?: throw NotFoundException("Especie con ID $speciesId no encontrada")

        pushToHistory(speciesId, existingSpecies, "UPDATE_COMPLETE")

        val updatedSpecies = existingSpecies.copy(
            speciesName = request.speciesName,
            speciesPhoto = request.speciesPhoto,
            functionalTypeId = request.functionalTypeId
        )
        val savedSpecies = speciesRepository.update(updatedSpecies)

        val speciesZones = speciesZoneRepository.findBySpeciesId(speciesId)
        val existingZone = speciesZones.find { it.studyZoneId == studyZoneId }
            ?: throw NotFoundException("Relación especie-zona no encontrada")

        val updatedZone = existingZone.copy(
            samplingUnit = request.samplingUnit,
            individualCount = request.individualCount,
            heightStratum = request.heightStratum
        )
        val savedZone = speciesZoneRepository.update(updatedZone)

        return Pair(savedSpecies, savedZone)
    }

    private fun normalizeSpeciesName(name: String): String {
        return name.trim().lowercase()
    }

    fun addToUniqueSet(projectId: Int, speciesName: String): Boolean {
        val normalized = normalizeSpeciesName(speciesName)
        val projectSet = uniqueSpeciesNames.getOrPut(projectId) { mutableSetOf() }
        return projectSet.add(normalized)
    }

    fun removeFromUniqueSet(projectId: Int, speciesName: String) {
        val normalized = normalizeSpeciesName(speciesName)
        uniqueSpeciesNames[projectId]?.remove(normalized)
    }

    fun isSpeciesNameUnique(projectId: Int, speciesName: String): Boolean {
        val normalized = normalizeSpeciesName(speciesName)
        return uniqueSpeciesNames[projectId]?.contains(normalized) != true
    }

    suspend fun createSpeciesWithUniquenessCheck(species: Species): Species {
        if (species.speciesName.isBlank()) {
            throw IllegalArgumentException("El nombre de la especie es obligatorio.")
        }

        if (!isSpeciesNameUnique(species.projectId, species.speciesName)) {
            throw IllegalArgumentException("La especie '${species.speciesName}' ya existe en este proyecto")
        }

        val saved = speciesRepository.save(species)
        addToUniqueSet(saved.projectId, saved.speciesName)
        pushToHistory(saved.speciesId, saved, "CREATE")

        return saved
    }

    suspend fun getUniqueSpeciesCount(projectId: Int): Int {
        return uniqueSpeciesNames[projectId]?.size ?: 0
    }

    suspend fun getAllUniqueSpeciesNames(projectId: Int): Set<String> {
        return uniqueSpeciesNames[projectId]?.toSet() ?: emptySet()
    }

    suspend fun compareProjectsSpecies(projectId1: Int, projectId2: Int): Map<String, Any> {
        val species1 = uniqueSpeciesNames[projectId1] ?: emptySet()
        val species2 = uniqueSpeciesNames[projectId2] ?: emptySet()

        val common = species1.intersect(species2)
        val exclusiveToProject1 = species1.subtract(species2)
        val exclusiveToProject2 = species2.subtract(species1)

        return mapOf(
            "project1Id" to projectId1,
            "project2Id" to projectId2,
            "commonSpecies" to common,
            "commonCount" to common.size,
            "exclusiveToProject1" to exclusiveToProject1,
            "exclusiveToProject1Count" to exclusiveToProject1.size,
            "exclusiveToProject2" to exclusiveToProject2,
            "exclusiveToProject2Count" to exclusiveToProject2.size,
            "totalUniqueAcrossBoth" to species1.union(species2).size
        )
    }

    suspend fun initializeUniqueSpeciesSet(projectId: Int) {
        val projectSpecies = speciesRepository.findByProjectId(projectId)
        val uniqueSet = mutableSetOf<String>()
        projectSpecies.forEach { species ->
            uniqueSet.add(normalizeSpeciesName(species.speciesName))
        }
        uniqueSpeciesNames[projectId] = uniqueSet
    }
}