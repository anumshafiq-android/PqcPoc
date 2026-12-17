package com.example.pqcpoc.export

import com.example.pqcpoc.model.Status

object StatusColors {
    const val HEADER = 0xFFEEEEEE.toInt()

    fun argb(s: Status): Int = when (s) {
        Status.HYBRID -> 0xFFC8E6C9.toInt()     // green
        Status.CLASSICAL -> 0xFFFFF59D.toInt()  // yellow
        Status.FAILED -> 0xFFFFCDD2.toInt()     // red
        Status.UNVERIFIED -> 0xFFE0E0E0.toInt() // grey
    }
}
