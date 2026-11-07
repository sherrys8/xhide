package dev.sherry.xhide.core

import java.lang.reflect.Constructor
import java.lang.reflect.Method

/**
 * A JVM method descriptor triple (`Lcom/foo/Bar;->a(ILjava/lang/String;)V`) that survives between
 * runs so a host member is DexKit-resolved once and then only looked up by reflection.
 */
class DexMethodDescriptor(desc: String) {

    val declaringClass: String
    val name: String
    val signature: String

    init {
        val arrow = desc.indexOf("->")
        val paren = desc.indexOf('(', arrow)
        require(arrow >= 0 && paren >= 0) { "malformed method descriptor: $desc" }
        declaringClass = normalizeClass(desc.substring(0, arrow))
        name = desc.substring(arrow + 2, paren)
        signature = desc.substring(paren)
    }

    constructor(className: String, methodName: String, methodSignature: String) : this(
        "${normalizeClass(className)}->$methodName$methodSignature"
    )

    override fun toString(): String = "$declaringClass->$name$signature"

    /** Dot-separated class name, which is what the diagnostics list and refelect expect. */
    val declaringClassName: String
        get() = declaringClass.substring(1, declaringClass.length - 1).replace('/', '.')

    fun getMethodInstance(loader: ClassLoader): Method {
        var current: Class<*>? = loader.loadClass(declaringClassName)
        var isSelf = true
        while (current != null) {
            current.declaredMethods.firstOrNull { candidate ->
                candidate.name == name && candidate.typeSignature() == signature &&
                    (isSelf || !candidate.isPrivateAndNotStatic())
            }?.let { return it }
            isSelf = false
            current = current.superclass
        }
        throw NoSuchMethodException(toString())
    }

    /** Supertype privates are not the override the caller means to reach. */
    private fun Method.isPrivateAndNotStatic(): Boolean =
        java.lang.reflect.Modifier.isPrivate(modifiers) && !java.lang.reflect.Modifier.isStatic(modifiers)

    fun getConstructorInstance(loader: ClassLoader): Constructor<*> {
        val clazz = loader.loadClass(declaringClassName)
        return clazz.declaredConstructors.firstOrNull { it.typeSignature() == signature }
            ?: throw NoSuchMethodException(toString())
    }

    private companion object {
        fun normalizeClass(raw: String): String = when {
            raw.startsWith("L") || raw.startsWith("[") -> raw
            else -> "L${raw.replace('.', '/')};"
        }

        fun Method.typeSignature(): String =
            "(" + parameterTypes.joinToString("") { it.typeSignature() } + ")" + returnType.typeSignature()

        fun Constructor<*>.typeSignature(): String =
            "(" + parameterTypes.joinToString("") { it.typeSignature() } + ")V"

        fun Class<*>.typeSignature(): String = when {
            isPrimitive -> when (this) {
                Void.TYPE -> "V"
                Integer.TYPE -> "I"
                java.lang.Boolean.TYPE -> "Z"
                java.lang.Character.TYPE -> "C"
                java.lang.Byte.TYPE -> "B"
                java.lang.Short.TYPE -> "S"
                java.lang.Float.TYPE -> "F"
                java.lang.Long.TYPE -> "J"
                java.lang.Double.TYPE -> "D"
                else -> error("not a primitive type: $name")
            }

            isArray -> "[" + componentType!!.typeSignature()
            else -> "L${name.replace('.', '/')};"
        }
    }
}
