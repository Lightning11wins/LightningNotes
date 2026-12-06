plugins {
	id("dev.kikugie.stonecutter")
}

stonecutter active "26.3"

stonecutter tasks {
	order("build")
	order("buildAndCollect")
	order("test")
}
