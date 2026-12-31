package com.anthonyla.paperize.domain.model

import java.util.Base64
import kotlin.random.Random

private val idEncoder = Base64.getUrlEncoder().withoutPadding()

internal fun newLibraryId(): String = idEncoder.encodeToString(Random.nextBytes(16))
