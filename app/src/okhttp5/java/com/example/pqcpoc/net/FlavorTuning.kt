package com.example.pqcpoc.net

import okhttp3.OkHttpClient

/** Disable happy-eyeballs racing so one run = one connection attempt. */
internal fun OkHttpClient.Builder.applyFlavorTuning(): OkHttpClient.Builder = fastFallback(false)
