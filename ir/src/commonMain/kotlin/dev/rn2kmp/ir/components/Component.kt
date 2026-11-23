package dev.rn2kmp.ir.components

import dev.rn2kmp.ir.callables.Callable

data class Component(
    val callable: Callable,
    val props: List<ComponentProp>,
    val events: List<ComponentEvent>,
)
