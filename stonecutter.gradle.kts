plugins {
    id("dev.kikugie.stonecutter")
}

stonecutter active "1.21.1-fabric"

stonecutter parameters {
    val (version, loader) = current.project.split('-', limit = 2)
    properties { tags(version, loader) }
    // `//? if fabric {` / `//? if neoforge {` in source files
    constants { match(loader, "fabric", "neoforge") }
}
