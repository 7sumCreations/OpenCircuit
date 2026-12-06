package io.github.opencircuit.app.sleep

/** The wearer's own 1-9 rating of a night, drawn as nine dots: the numbers and the words a screen reader says. */
object RatingDots {

    /** How many dots there are: ratings 1 to 9. */
    const val COUNT = 9

    /** The least a dot's touch target measures, in dp, on both sides. */
    const val MIN_TARGET_DP = 48

    /** What a screen reader says for dot [n] when the night is rated [rating] (0: not rated). */
    fun description(n: Int, rating: Int): String = if (n == rating) "$n of $COUNT, your rating" else "$n of $COUNT"

    /** Whether dot [n] is filled for [rating]: every dot up to the rating. */
    fun filled(n: Int, rating: Int): Boolean = n in 1..rating
}
