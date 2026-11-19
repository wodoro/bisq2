plugins {
    id("bisq.java-library")
    id("bisq.javafx-tests")
    application
    alias(libs.plugins.openjfx)
}

application {
    mainClass.set("bisq.desktop_ui_harness_app.DesktopUiHarnessApp")
}

javafx {
    version = libs.versions.javafx.get()
    modules = listOf("javafx.controls", "javafx.media", "javafx.swing")
}

dependencies {
    implementation("bisq:desktop-automation")
    implementation("bisq:desktop-automation-contract")
    implementation(project(":desktop"))
    implementation(project(":desktop-app"))
    // HarnessDesktopExecutable reaches the services, and MuSigOfferFixture builds an offer and its maker
    implementation("bisq:account")
    implementation("bisq:application")
    implementation("bisq:common")
    // MuSigClosedTradeFixture builds the contracts of the closed trades
    implementation("bisq:contract")
    implementation("bisq:java-se")
    implementation("bisq:offer")
    implementation("bisq:persistence")
    implementation("bisq:security")
    implementation("bisq:trade")
    implementation("bisq:user")
    implementation("network:network")
    implementation("network:network-identity")
    // MuSigClosedTradeFixture writes the store file as the persistence module does (a delimited Any)
    implementation(libs.protobuf.java)

    testImplementation("bisq:chat")
    testImplementation("bisq:i18n")
    testImplementation("bisq:settings")
}

tasks {
    distZip {
        enabled = false
    }

    distTar {
        enabled = false
    }
}
