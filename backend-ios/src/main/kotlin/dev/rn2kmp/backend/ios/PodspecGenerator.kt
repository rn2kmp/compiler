package dev.rn2kmp.backend.ios

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.registry.Registry

class PodspecGenerator : Backend<IosBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: IosBackendConfiguration,
    ): List<GeneratedFile> = buildList {
        add(
            GeneratedFile(
                relativePath = "rn2kmp-react-native.podspec",
                content = """
                require "json"

                package = JSON.parse(File.read(File.join(__dir__, "package.json")))

                Pod::Spec.new do |s|
                  s.name         = "react-native-kmp"
                  s.version      = package["version"]
                  s.summary      = package["description"]
                  s.homepage     = "https://github.com/nathanfallet/react-native-kmp"
                  s.license      = { :type => "MIT" }
                  s.author       = "Nathan Fallet"

                  s.platforms    = { :ios => "15.1" }
                  s.source       = { :git => s.homepage, :tag => s.version.to_s }
                  s.source_files = "ios/**/*.{h,m,mm,cpp}"

                  s.dependency "React-Core"
                  s.dependency "shared"

                  install_modules_dependencies(s)
                end
                """.trimIndent(),
                destination = FileDestination.REACT_NATIVE_PACKAGE
            )
        )
    }
}
