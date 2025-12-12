package com.sylvara.domain.models

import kotlinx.serialization.Serializable

@Serializable
data class HierarchyNode(
    val id: Int,
    val name: String,
    val type: NodeType,
    val children: MutableList<HierarchyNode> = mutableListOf(),
    val metadata: Map<String, String> = emptyMap()
)

enum class NodeType {
    PROJECT, STUDY_ZONE, SPECIES
}

@Serializable
data class ProjectHierarchy(
    val root: HierarchyNode,
    val totalNodes: Int,
    val maxDepth: Int
)