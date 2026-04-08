package com.rescuecircle.utils

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

object AssetUtils {
    private const val TAG = "AssetUtils"

    /**
     * Copies all files from assets/osm_tiles to the app's internal osm_tiles directory.
     * This allows OSMdroid to find pre-bundled .sqlite maps.
     */
    fun copyMapAssetsToInternal(context: Context) {
        val assetManager = context.assets
        val destFolder = File(context.getExternalFilesDir(null), "osm_tiles")
        
        if (!destFolder.exists()) {
            destFolder.mkdirs()
        }

        try {
            // Lists files in "assets/osm_tiles"
            val files = assetManager.list("osm_tiles") ?: return
            
            for (filename in files) {
                val outFile = File(destFolder, filename)
                
                // Only copy if it doesn't already exist to save time/battery
                if (outFile.exists()) continue

                assetManager.open("osm_tiles/$filename").use { input ->
                    FileOutputStream(outFile).use { output ->
                        input.copyTo(output)
                    }
                }
                Log.d(TAG, "Successfully copied map asset: $filename")
            }
        } catch (e: IOException) {
            Log.e(TAG, "Failed to copy map assets", e)
        }
    }
}
