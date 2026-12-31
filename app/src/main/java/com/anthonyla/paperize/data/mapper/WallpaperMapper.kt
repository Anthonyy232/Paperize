package com.anthonyla.paperize.data.mapper

import com.anthonyla.paperize.data.database.entities.ExcludedWallpaperEntity
import com.anthonyla.paperize.data.database.entities.WallpaperEntity
import com.anthonyla.paperize.domain.model.Wallpaper

fun WallpaperEntity.toDomainModel(): Wallpaper =
    Wallpaper(
        id = id,
        albumId = albumId,
        folderId = folderId,
        uri = uri,
        fileName = fileName,
        dateModified = dateModified,
        displayOrder = displayOrder,
        addedAt = addedAt,
        horizontalBias = horizontalBias,
        verticalBias = verticalBias,
        zoom = zoom,
    )

fun Wallpaper.toEntity(displayOrder: Int = this.displayOrder): WallpaperEntity =
    WallpaperEntity(
        id = id,
        albumId = albumId,
        folderId = folderId,
        uri = uri,
        fileName = fileName,
        dateModified = dateModified,
        displayOrder = displayOrder,
        addedAt = addedAt,
        horizontalBias = horizontalBias,
        verticalBias = verticalBias,
        zoom = zoom,
    )

fun Wallpaper.toExcludedEntity(folderId: String): ExcludedWallpaperEntity =
    ExcludedWallpaperEntity(
        folderId = folderId,
        uri = uri,
        id = id,
        fileName = fileName,
        dateModified = dateModified,
        displayOrder = displayOrder,
        addedAt = addedAt,
        horizontalBias = horizontalBias,
        verticalBias = verticalBias,
        zoom = zoom,
    )
