plugins { `java-library` }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

sourceSets.main { java.srcDir(rootProject.file("native-dist/java")) }

dependencies {
    compileOnly("androidx.annotation:annotation:1.9.1")
}
