package com.fundamentalanalysis.app.domain.repository

import com.fundamentalanalysis.app.domain.model.MacroData
import com.fundamentalanalysis.app.domain.model.MacroResult
import kotlinx.coroutines.flow.Flow

/**
 * The optional macroeconomic data set. Nothing is downloaded or shown until the user turns it on
 * (Data screen); turning it off deletes the downloaded copy.
 */
interface MacroRepository {
    fun observeEnabled(): Flow<Boolean>
    /** The stored data while macro data is on; null when off or not downloaded yet. */
    fun observeMacro(): Flow<MacroData?>
    /** On: downloads the data now. Off: deletes it. */
    suspend fun setEnabled(enabled: Boolean): MacroResult
    /** Checks for a newer published version (only while on). */
    suspend fun refresh(): MacroResult
    /** Refreshes when on and the stored copy is missing or was last checked more than a day ago. */
    suspend fun refreshIfStale()
}
