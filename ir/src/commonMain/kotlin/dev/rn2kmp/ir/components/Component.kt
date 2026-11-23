package dev.rn2kmp.ir.components

import dev.rn2kmp.ir.callables.Callable
import kotlinx.serialization.Serializable

@Serializable
data class Component(
    val callable: Callable,
    val props: List<ComponentProp>,
    val events: List<ComponentEvent>,
    val parameterBindings: List<ComponentParameterBinding> = props.map {
        ComponentParameterBinding.Prop(it.parameterName, it.exportedName)
    } + events.map {
        ComponentParameterBinding.Event(it.parameterName, it.exportedName)
    },
)
