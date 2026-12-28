package com.example.domain

import java.security.SecureRandom
import kotlin.random.Random

/** Arithmetic challenge tiers are intentionally disjoint by operation and operand range. */
enum class AlarmQuestDifficulty {
    EASY,
    MEDIUM,
    HARD
}

enum class AlarmQuestOperation(val symbol: String) {
    ADD("+"),
    SUBTRACT("−"),
    MULTIPLY("×"),
    DIVIDE("÷")
}

/** Common task contract; future non-arithmetic quests can provide their own prompt and validator. */
interface AlarmQuestTask {
    val type: String
    val prompt: String
    fun isValid(): Boolean
}

data class AlarmQuestChallenge(
    val left: Int,
    val operation: AlarmQuestOperation,
    val right: Int,
    val answer: Int,
    val difficulty: AlarmQuestDifficulty
) : AlarmQuestTask {
    override val type: String get() = "arithmetic"
    override val prompt: String get() = "$left ${operation.symbol} $right = ?"

    override fun toString(): String = "AlarmQuestChallenge(type=$type, difficulty=$difficulty, prompt=$prompt)"

    override fun isValid(): Boolean {
        if (left <= 0 || right <= 0) return false
        val calculated = when (operation) {
            AlarmQuestOperation.ADD -> left + right
            AlarmQuestOperation.SUBTRACT -> left - right
            AlarmQuestOperation.MULTIPLY -> left * right
            AlarmQuestOperation.DIVIDE -> if (right != 0 && left % right == 0) left / right else return false
        }
        if (calculated != answer || answer < 0) return false
        return when (difficulty) {
            AlarmQuestDifficulty.EASY -> operation in setOf(
                AlarmQuestOperation.ADD, AlarmQuestOperation.SUBTRACT
            ) && left in 1..20 && right in 1..20
            AlarmQuestDifficulty.MEDIUM -> operation == AlarmQuestOperation.MULTIPLY &&
                left in 2..12 && right in 2..12
            AlarmQuestDifficulty.HARD -> when (operation) {
                AlarmQuestOperation.MULTIPLY -> left in 12..25 && right in 12..25
                AlarmQuestOperation.DIVIDE -> answer in 12..25 && right in 3..15
                else -> false
            }
        }
    }

    fun accepts(input: String): Boolean {
        val normalized = input.trim().map { character ->
            if (character == '-') character else character.digitToIntOrNull()?.digitToChar() ?: character
        }.joinToString("")
        return normalized.toIntOrNull() == answer && isValid()
    }

    companion object {
        fun generate(difficulty: AlarmQuestDifficulty, random: Random = Random(SecureRandom().nextLong())): AlarmQuestChallenge {
            val challenge = when (difficulty) {
                AlarmQuestDifficulty.EASY -> {
                    val left = random.nextInt(1, 21)
                    val right = random.nextInt(1, 21)
                    if (random.nextBoolean()) {
                        AlarmQuestChallenge(left, AlarmQuestOperation.ADD, right, left + right, difficulty)
                    } else {
                        val high = maxOf(left, right)
                        val low = minOf(left, right)
                        AlarmQuestChallenge(high, AlarmQuestOperation.SUBTRACT, low, high - low, difficulty)
                    }
                }
                AlarmQuestDifficulty.MEDIUM -> {
                    val left = random.nextInt(2, 13)
                    val right = random.nextInt(2, 13)
                    AlarmQuestChallenge(left, AlarmQuestOperation.MULTIPLY, right, left * right, difficulty)
                }
                AlarmQuestDifficulty.HARD -> {
                    if (random.nextBoolean()) {
                        val left = random.nextInt(12, 26)
                        val right = random.nextInt(12, 26)
                        AlarmQuestChallenge(left, AlarmQuestOperation.MULTIPLY, right, left * right, difficulty)
                    } else {
                        val divisor = random.nextInt(3, 16)
                        val quotient = random.nextInt(12, 26)
                        AlarmQuestChallenge(
                            divisor * quotient, AlarmQuestOperation.DIVIDE, divisor, quotient, difficulty
                        )
                    }
                }
            }
            check(challenge.isValid())
            return challenge
        }
    }
}
