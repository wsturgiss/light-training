package com.wsturgiss.training.model

data class IntervalScheme(
    val id: String,
    val name: String,
    val workSeconds: Int,
    val restSeconds: Int,
    val rounds: Int,
)
