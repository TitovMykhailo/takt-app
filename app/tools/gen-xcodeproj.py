#!/usr/bin/env python3
"""Writes iosApp/iosApp.xcodeproj/project.pbxproj. Run from app/: python3 tools/gen-xcodeproj.py"""
import hashlib, os

def oid(name):
    return hashlib.md5(name.encode()).hexdigest()[:24].upper()

swift = ["CloudBridge.swift", "iOSApp.swift", "SpeechBridge.swift", "OcrBridge.swift", "FilesBridge.swift", "ModelBridge.swift", "SecurityBridge.swift", "CalendarBridge.swift", "LinkBridge.swift", "Intents.swift", "LiveBridge.swift", "StoreBridge.swift", "MeetingBridge.swift", "PencilBridge.swift", "LlamaBridge.swift"]
resources = ["Assets.xcassets", "PrivacyInfo.xcprivacy"]
other = ["Info.plist"]
ftype = {".swift": "sourcecode.swift", ".xcassets": "folder.assetcatalog", ".xcprivacy": "text.xml", ".plist": "text.plist.xml"}

P = oid("project"); T = oid("target"); MAIN = oid("group.main"); APPG = oid("group.app"); PRODG = oid("group.products")
APP = oid("product.app"); SRC = oid("phase.sources"); RES = oid("phase.resources"); FW = oid("phase.frameworks"); SH = oid("phase.kotlin")
PCL = oid("cl.project"); TCL = oid("cl.target")
PDBG, PREL, TDBG, TREL = oid("cfg.p.debug"), oid("cfg.p.release"), oid("cfg.t.debug"), oid("cfg.t.release")
# The «Сказать дело» widget: an app extension embedded in the app.
wswift = ["TaktWidget.swift", "NowAttributes.swift", "NowLiveActivity.swift", "OpenIntents.swift", "Controls.swift", "SharedGlance.swift", "LastMeetingWidget.swift"]
# Files of the widget folder compiled into the app too (the Live Activity attributes).
shared_w = ["NowAttributes.swift", "OpenIntents.swift", "SharedGlance.swift"]
wother = ["Info.plist"]
WT = oid("w.target"); WG = oid("w.group"); WAPPEX = oid("w.product"); WSRC = oid("w.phase.sources"); WFW = oid("w.phase.frameworks"); WRES = oid("w.phase.resources")
WCL = oid("w.cl"); WDBG, WREL = oid("w.cfg.debug"), oid("w.cfg.release")
# Localized resources: one variant group per file, with en and ru.
langs = ["en", "ru", "uk"]
# Siri speaks no Ukrainian: App Shortcuts phrases stay English and Russian.
def langs_for(f): return ["en", "ru"] if f == "AppShortcuts.strings" else langs
astrings = ["InfoPlist.strings", "Localizable.strings", "AppShortcuts.strings"]
wstrings = ["Localizable.strings"]
LLF = oid("phase.llama.fetch"); LLE = oid("phase.llama.embed")
EMBED = oid("phase.embed"); EMBEDBF = oid("bf.embed.widget"); DEP = oid("dep.widget"); PROXY = oid("proxy.widget")

def ext(f): return os.path.splitext(f)[1]
L = []
w = L.append
w("// !$*UTF8*$!\n{\n\tarchiveVersion = 1;\n\tclasses = {\n\t};\n\tobjectVersion = 56;\n\tobjects = {\n")
w("\n/* Begin PBXBuildFile section */\n")
for f in swift:
    w(f"\t\t{oid('bf.'+f)} /* {f} in Sources */ = {{isa = PBXBuildFile; fileRef = {oid('fr.'+f)} /* {f} */; }};\n")
for f in resources:
    w(f"\t\t{oid('bf.'+f)} /* {f} in Resources */ = {{isa = PBXBuildFile; fileRef = {oid('fr.'+f)} /* {f} */; }};\n")
for f in wswift:
    w(f"\t\t{oid('w.bf.'+f)} /* {f} in Sources */ = {{isa = PBXBuildFile; fileRef = {oid('w.fr.'+f)} /* {f} */; }};\n")
for f in shared_w:
    w(f"\t\t{oid('a.bf.'+f)} /* {f} in Sources */ = {{isa = PBXBuildFile; fileRef = {oid('w.fr.'+f)} /* {f} */; }};\n")
for f in astrings:
    w(f"\t\t{oid('bf.'+f)} /* {f} in Resources */ = {{isa = PBXBuildFile; fileRef = {oid('vg.'+f)} /* {f} */; }};\n")
for f in wstrings:
    w(f"\t\t{oid('w.bf.'+f)} /* {f} in Resources */ = {{isa = PBXBuildFile; fileRef = {oid('w.vg.'+f)} /* {f} */; }};\n")
w(f"\t\t{EMBEDBF} /* TaktWidget.appex in Embed Foundation Extensions */ = {{isa = PBXBuildFile; fileRef = {WAPPEX} /* TaktWidget.appex */; settings = {{ATTRIBUTES = (RemoveHeadersOnCopy, ); }}; }};\n")
w("/* End PBXBuildFile section */\n\n/* Begin PBXContainerItemProxy section */\n")
w(f"\t\t{PROXY} /* PBXContainerItemProxy */ = {{\n\t\t\tisa = PBXContainerItemProxy;\n\t\t\tcontainerPortal = {P} /* Project object */;\n\t\t\tproxyType = 1;\n\t\t\tremoteGlobalIDString = {WT};\n\t\t\tremoteInfo = TaktWidget;\n\t\t}};\n")
w("/* End PBXContainerItemProxy section */\n\n/* Begin PBXCopyFilesBuildPhase section */\n")
w(f"\t\t{EMBED} /* Embed Foundation Extensions */ = {{\n\t\t\tisa = PBXCopyFilesBuildPhase;\n\t\t\tbuildActionMask = 2147483647;\n\t\t\tdstPath = \"\";\n\t\t\tdstSubfolderSpec = 13;\n\t\t\tfiles = (\n\t\t\t\t{EMBEDBF} /* TaktWidget.appex in Embed Foundation Extensions */,\n\t\t\t);\n\t\t\tname = \"Embed Foundation Extensions\";\n\t\t\trunOnlyForDeploymentPostprocessing = 0;\n\t\t}};\n")
w("/* End PBXCopyFilesBuildPhase section */\n\n/* Begin PBXFileReference section */\n")
w(f"\t\t{APP} /* Takt.app */ = {{isa = PBXFileReference; explicitFileType = wrapper.application; includeInIndex = 0; path = Takt.app; sourceTree = BUILT_PRODUCTS_DIR; }};\n")
for f in swift + resources + other:
    w(f"\t\t{oid('fr.'+f)} /* {f} */ = {{isa = PBXFileReference; lastKnownFileType = {ftype[ext(f)]}; path = {f}; sourceTree = \"<group>\"; }};\n")
w(f"\t\t{WAPPEX} /* TaktWidget.appex */ = {{isa = PBXFileReference; explicitFileType = \"wrapper.app-extension\"; includeInIndex = 0; path = TaktWidget.appex; sourceTree = BUILT_PRODUCTS_DIR; }};\n")
for f in wswift + wother:
    w(f"\t\t{oid('w.fr.'+f)} /* {f} */ = {{isa = PBXFileReference; lastKnownFileType = {ftype[ext(f)]}; path = {f}; sourceTree = \"<group>\"; }};\n")
for pre, files in (("", astrings), ("w.", wstrings)):
    for f in files:
        for l in langs_for(f):
            w(f"\t\t{oid(pre+'fr.'+l+'.'+f)} /* {l} */ = {{isa = PBXFileReference; lastKnownFileType = text.plist.strings; name = {l}; path = {l}.lproj/{f}; sourceTree = \"<group>\"; }};\n")
w("/* End PBXFileReference section */\n\n/* Begin PBXFrameworksBuildPhase section */\n")
for i in (FW, WFW):
    w(f"\t\t{i} /* Frameworks */ = {{\n\t\t\tisa = PBXFrameworksBuildPhase;\n\t\t\tbuildActionMask = 2147483647;\n\t\t\tfiles = (\n\t\t\t);\n\t\t\trunOnlyForDeploymentPostprocessing = 0;\n\t\t}};\n")
w("/* End PBXFrameworksBuildPhase section */\n\n/* Begin PBXGroup section */\n")
w(f"\t\t{MAIN} = {{\n\t\t\tisa = PBXGroup;\n\t\t\tchildren = (\n\t\t\t\t{APPG} /* iosApp */,\n\t\t\t\t{WG} /* TaktWidget */,\n\t\t\t\t{PRODG} /* Products */,\n\t\t\t);\n\t\t\tsourceTree = \"<group>\";\n\t\t}};\n")
w(f"\t\t{APPG} /* iosApp */ = {{\n\t\t\tisa = PBXGroup;\n\t\t\tchildren = (\n")
for f in swift + resources + other:
    w(f"\t\t\t\t{oid('fr.'+f)} /* {f} */,\n")
for f in astrings:
    w(f"\t\t\t\t{oid('vg.'+f)} /* {f} */,\n")
w(f"\t\t\t);\n\t\t\tpath = iosApp;\n\t\t\tsourceTree = \"<group>\";\n\t\t}};\n")
w(f"\t\t{WG} /* TaktWidget */ = {{\n\t\t\tisa = PBXGroup;\n\t\t\tchildren = (\n")
for f in wswift + wother:
    w(f"\t\t\t\t{oid('w.fr.'+f)} /* {f} */,\n")
for f in wstrings:
    w(f"\t\t\t\t{oid('w.vg.'+f)} /* {f} */,\n")
w(f"\t\t\t);\n\t\t\tpath = TaktWidget;\n\t\t\tsourceTree = \"<group>\";\n\t\t}};\n")
w(f"\t\t{PRODG} /* Products */ = {{\n\t\t\tisa = PBXGroup;\n\t\t\tchildren = (\n\t\t\t\t{APP} /* Takt.app */,\n\t\t\t\t{WAPPEX} /* TaktWidget.appex */,\n\t\t\t);\n\t\t\tname = Products;\n\t\t\tsourceTree = \"<group>\";\n\t\t}};\n")
w("/* End PBXGroup section */\n\n/* Begin PBXNativeTarget section */\n")
w(f"\t\t{T} /* iosApp */ = {{\n\t\t\tisa = PBXNativeTarget;\n\t\t\tbuildConfigurationList = {TCL} /* Build configuration list for PBXNativeTarget \"iosApp\" */;\n\t\t\tbuildPhases = (\n\t\t\t\t{SH} /* Compile Kotlin Framework */,\n\t\t\t\t{LLF} /* Fetch llama.cpp */,\n\t\t\t\t{SRC} /* Sources */,\n\t\t\t\t{FW} /* Frameworks */,\n\t\t\t\t{RES} /* Resources */,\n\t\t\t\t{EMBED} /* Embed Foundation Extensions */,\n\t\t\t\t{LLE} /* Embed llama.cpp */,\n\t\t\t);\n\t\t\tbuildRules = (\n\t\t\t);\n\t\t\tdependencies = (\n\t\t\t\t{DEP} /* PBXTargetDependency */,\n\t\t\t);\n\t\t\tname = iosApp;\n\t\t\tproductName = iosApp;\n\t\t\tproductReference = {APP} /* Takt.app */;\n\t\t\tproductType = \"com.apple.product-type.application\";\n\t\t}};\n")
w(f"\t\t{WT} /* TaktWidget */ = {{\n\t\t\tisa = PBXNativeTarget;\n\t\t\tbuildConfigurationList = {WCL} /* Build configuration list for PBXNativeTarget \"TaktWidget\" */;\n\t\t\tbuildPhases = (\n\t\t\t\t{WSRC} /* Sources */,\n\t\t\t\t{WFW} /* Frameworks */,\n\t\t\t\t{WRES} /* Resources */,\n\t\t\t);\n\t\t\tbuildRules = (\n\t\t\t);\n\t\t\tdependencies = (\n\t\t\t);\n\t\t\tname = TaktWidget;\n\t\t\tproductName = TaktWidget;\n\t\t\tproductReference = {WAPPEX} /* TaktWidget.appex */;\n\t\t\tproductType = \"com.apple.product-type.app-extension\";\n\t\t}};\n")
w("/* End PBXNativeTarget section */\n\n/* Begin PBXProject section */\n")
w(f"\t\t{P} /* Project object */ = {{\n\t\t\tisa = PBXProject;\n\t\t\tattributes = {{\n\t\t\t\tBuildIndependentTargetsInParallel = 1;\n\t\t\t\tLastSwiftUpdateCheck = 1600;\n\t\t\t\tLastUpgradeCheck = 1600;\n\t\t\t}};\n\t\t\tbuildConfigurationList = {PCL} /* Build configuration list for PBXProject \"iosApp\" */;\n\t\t\tcompatibilityVersion = \"Xcode 14.0\";\n\t\t\tdevelopmentRegion = ru;\n\t\t\thasScannedForEncodings = 0;\n\t\t\tknownRegions = (\n\t\t\t\tru,\n\t\t\t\ten,\n\t\t\t\tuk,\n\t\t\t\tBase,\n\t\t\t);\n\t\t\tmainGroup = {MAIN};\n\t\t\tproductRefGroup = {PRODG} /* Products */;\n\t\t\tprojectDirPath = \"\";\n\t\t\tprojectRoot = \"\";\n\t\t\ttargets = (\n\t\t\t\t{T} /* iosApp */,\n\t\t\t\t{WT} /* TaktWidget */,\n\t\t\t);\n\t\t}};\n")
w("/* End PBXProject section */\n\n/* Begin PBXResourcesBuildPhase section */\n")
w(f"\t\t{RES} /* Resources */ = {{\n\t\t\tisa = PBXResourcesBuildPhase;\n\t\t\tbuildActionMask = 2147483647;\n\t\t\tfiles = (\n")
for f in resources + astrings:
    w(f"\t\t\t\t{oid('bf.'+f)} /* {f} in Resources */,\n")
w("\t\t\t);\n\t\t\trunOnlyForDeploymentPostprocessing = 0;\n\t\t};\n")
w(f"\t\t{WRES} /* Resources */ = {{\n\t\t\tisa = PBXResourcesBuildPhase;\n\t\t\tbuildActionMask = 2147483647;\n\t\t\tfiles = (\n" + "".join(f"\t\t\t\t{oid('w.bf.'+f)} /* {f} in Resources */,\n" for f in wstrings) + f"\t\t\t);\n\t\t\trunOnlyForDeploymentPostprocessing = 0;\n\t\t}};\n")
w("/* End PBXResourcesBuildPhase section */\n\n/* Begin PBXShellScriptBuildPhase section */\n")
script = 'if [ \\"YES\\" = \\"$OVERRIDE_KOTLIN_BUILD_IDE_SUPPORTED\\" ]; then\\n  echo \\"Skipping Gradle build task invocation due to OVERRIDE_KOTLIN_BUILD_IDE_SUPPORTED environment variable set to \\\\\\"YES\\\\\\"\\"\\n  exit 0\\nfi\\ncd \\"$SRCROOT/..\\"\\n./gradlew :shared:embedAndSignAppleFrameworkForXcode\\n'
w(f"\t\t{SH} /* Compile Kotlin Framework */ = {{\n\t\t\tisa = PBXShellScriptBuildPhase;\n\t\t\tbuildActionMask = 2147483647;\n\t\t\tfiles = (\n\t\t\t);\n\t\t\tinputFileListPaths = (\n\t\t\t);\n\t\t\tinputPaths = (\n\t\t\t);\n\t\t\tname = \"Compile Kotlin Framework\";\n\t\t\toutputFileListPaths = (\n\t\t\t);\n\t\t\toutputPaths = (\n\t\t\t);\n\t\t\trunOnlyForDeploymentPostprocessing = 0;\n\t\t\tshellPath = /bin/sh;\n\t\t\tshellScript = \"{script}\";\n\t\t\talwaysOutOfDate = 1;\n\t\t}};\n")
for pid, pname, arg in ((LLF, "Fetch llama.cpp", "fetch"), (LLE, "Embed llama.cpp", "embed")):
    w(f"\t\t{pid} /* {pname} */ = {{\n\t\t\tisa = PBXShellScriptBuildPhase;\n\t\t\tbuildActionMask = 2147483647;\n\t\t\tfiles = (\n\t\t\t);\n\t\t\tinputFileListPaths = (\n\t\t\t);\n\t\t\tinputPaths = (\n\t\t\t);\n\t\t\tname = \"{pname}\";\n\t\t\toutputFileListPaths = (\n\t\t\t);\n\t\t\toutputPaths = (\n\t\t\t);\n\t\t\trunOnlyForDeploymentPostprocessing = 0;\n\t\t\tshellPath = /bin/sh;\n\t\t\tshellScript = \"sh \\\"$SRCROOT/../tools/llama.sh\\\" {arg}\\n\";\n\t\t\talwaysOutOfDate = 1;\n\t\t}};\n")
w("/* End PBXShellScriptBuildPhase section */\n\n/* Begin PBXSourcesBuildPhase section */\n")
w(f"\t\t{SRC} /* Sources */ = {{\n\t\t\tisa = PBXSourcesBuildPhase;\n\t\t\tbuildActionMask = 2147483647;\n\t\t\tfiles = (\n")
for f in swift:
    w(f"\t\t\t\t{oid('bf.'+f)} /* {f} in Sources */,\n")
for f in shared_w:
    w(f"\t\t\t\t{oid('a.bf.'+f)} /* {f} in Sources */,\n")
w("\t\t\t);\n\t\t\trunOnlyForDeploymentPostprocessing = 0;\n\t\t};\n")
w(f"\t\t{WSRC} /* Sources */ = {{\n\t\t\tisa = PBXSourcesBuildPhase;\n\t\t\tbuildActionMask = 2147483647;\n\t\t\tfiles = (\n")
for f in wswift:
    w(f"\t\t\t\t{oid('w.bf.'+f)} /* {f} in Sources */,\n")
w("\t\t\t);\n\t\t\trunOnlyForDeploymentPostprocessing = 0;\n\t\t};\n")
w("/* End PBXSourcesBuildPhase section */\n\n/* Begin PBXTargetDependency section */\n")
w(f"\t\t{DEP} /* PBXTargetDependency */ = {{\n\t\t\tisa = PBXTargetDependency;\n\t\t\ttarget = {WT} /* TaktWidget */;\n\t\t\ttargetProxy = {PROXY} /* PBXContainerItemProxy */;\n\t\t}};\n")
w("/* End PBXTargetDependency section */\n\n/* Begin PBXVariantGroup section */\n")
for pre, files in (("", astrings), ("w.", wstrings)):
    for f in files:
        w(f"\t\t{oid(pre+'vg.'+f)} /* {f} */ = {{\n\t\t\tisa = PBXVariantGroup;\n\t\t\tchildren = (\n")
        for l in langs_for(f):
            w(f"\t\t\t\t{oid(pre+'fr.'+l+'.'+f)} /* {l} */,\n")
        w(f"\t\t\t);\n\t\t\tname = {f};\n\t\t\tsourceTree = \"<group>\";\n\t\t}};\n")
w("/* End PBXVariantGroup section */\n\n/* Begin XCBuildConfiguration section */\n")

common = {
    "ALWAYS_SEARCH_USER_PATHS": "NO", "CLANG_ENABLE_MODULES": "YES", "CLANG_ENABLE_OBJC_ARC": "YES",
    "ENABLE_STRICT_OBJC_MSGSEND": "YES", "GCC_NO_COMMON_BLOCKS": "YES", "IPHONEOS_DEPLOYMENT_TARGET": "16.0",
    "SDKROOT": "iphoneos", "SWIFT_VERSION": "5.0", "ENABLE_USER_SCRIPT_SANDBOXING": "NO",
    # One place for the bundle ID: the app is APP_BUNDLE_ID, the widget APP_BUNDLE_ID.widget.
    "APP_BUNDLE_ID": "app.takt",
}
def proj(debug):
    d = dict(common)
    d.update({"DEBUG_INFORMATION_FORMAT": "dwarf" if debug else "\"dwarf-with-dsym\"", "ONLY_ACTIVE_ARCH": "YES" if debug else "NO",
              "SWIFT_OPTIMIZATION_LEVEL": "\"-Onone\"" if debug else "\"-O\"", "ENABLE_TESTABILITY": "YES" if debug else "NO",
              "SWIFT_COMPILATION_MODE": "singlefile" if debug else "wholemodule", "VALIDATE_PRODUCT": "NO" if debug else "YES"})
    if debug: d["GCC_OPTIMIZATION_LEVEL"] = "0"
    return d
tgt = {
    "ASSETCATALOG_COMPILER_APPICON_NAME": "AppIcon", "ASSETCATALOG_COMPILER_GLOBAL_ACCENT_COLOR_NAME": "AccentColor",
    "CODE_SIGN_STYLE": "Automatic", "CURRENT_PROJECT_VERSION": "1", "DEVELOPMENT_TEAM": "\"\"",
    "ENABLE_PREVIEWS": "NO", "GENERATE_INFOPLIST_FILE": "NO", "INFOPLIST_FILE": "iosApp/Info.plist",
    "LD_RUNPATH_SEARCH_PATHS": "(\n\t\t\t\t\t\"$(inherited)\",\n\t\t\t\t\t\"@executable_path/Frameworks\",\n\t\t\t\t)",
    "FRAMEWORK_SEARCH_PATHS": "(\n\t\t\t\t\t\"$(inherited)\",\n\t\t\t\t\t\"$(SRCROOT)/../shared/build/xcode-frameworks/$(CONFIGURATION)/$(SDK_NAME)\",\n\t\t\t\t)",
    "OTHER_LDFLAGS": "(\n\t\t\t\t\t\"$(inherited)\",\n\t\t\t\t\t\"-framework\",\n\t\t\t\t\tShared,\n\t\t\t\t\t\"-weak_framework\",\n\t\t\t\t\tFoundationModels,\n\t\t\t\t)",
    "MARKETING_VERSION": "1.0", "PRODUCT_BUNDLE_IDENTIFIER": "\"$(APP_BUNDLE_ID)\"", "PRODUCT_NAME": "Takt",
    "SUPPORTED_PLATFORMS": "\"iphoneos iphonesimulator\"", "SUPPORTS_MACCATALYST": "NO", "TARGETED_DEVICE_FAMILY": "\"1,2\"",
    "SWIFT_EMIT_LOC_STRINGS": "NO",
    # iCloud needs a paid Apple Developer account: off by default, so a free Apple ID can still install the app.
    # TAKT_ICLOUD = YES turns it on (the TestFlight job does; in Xcode: Build Settings → User-Defined).
    "TAKT_ICLOUD": "NO",
    "CODE_SIGN_ENTITLEMENTS": "\"$(TAKT_ENTITLEMENTS_$(TAKT_ICLOUD))\"",
    "TAKT_ENTITLEMENTS_YES": "iosApp/iCloud.entitlements",
    "TAKT_ENTITLEMENTS_NO": "\"\"",
    # llama.cpp (on-device AI for Russian and Ukrainian) needs iOS 16.4; every iPhone with iOS 16 can update to it.
    "IPHONEOS_DEPLOYMENT_TARGET": "16.4",
    # Device builds only: the llama.cpp release has no simulator slice.
    "\"FRAMEWORK_SEARCH_PATHS[sdk=iphoneos*]\"": "(\n\t\t\t\t\t\"$(inherited)\",\n\t\t\t\t\t\"$(SRCROOT)/../shared/build/xcode-frameworks/$(CONFIGURATION)/$(SDK_NAME)\",\n\t\t\t\t\t\"$(SRCROOT)/Vendor\",\n\t\t\t\t)",
    "\"OTHER_LDFLAGS[sdk=iphoneos*]\"": "(\n\t\t\t\t\t\"$(inherited)\",\n\t\t\t\t\t\"-framework\",\n\t\t\t\t\tShared,\n\t\t\t\t\t\"-weak_framework\",\n\t\t\t\t\tFoundationModels,\n\t\t\t\t\t\"-framework\",\n\t\t\t\t\tllama,\n\t\t\t\t)",
    # Compose Multiplatform ships no Intel simulator binaries: simulators build for Apple silicon only.
    "\"EXCLUDED_ARCHS[sdk=iphonesimulator*]\"": "x86_64",
}
def cfg(i, name, d):
    w(f"\t\t{i} /* {name} */ = {{\n\t\t\tisa = XCBuildConfiguration;\n\t\t\tbuildSettings = {{\n")
    for k in sorted(d): w(f"\t\t\t\t{k} = {d[k]};\n")
    w(f"\t\t\t}};\n\t\t\tname = {name};\n\t\t}};\n")
wtgt = {
    "CODE_SIGN_STYLE": "Automatic", "CURRENT_PROJECT_VERSION": "1", "DEVELOPMENT_TEAM": "\"\"",
    "GENERATE_INFOPLIST_FILE": "NO", "INFOPLIST_FILE": "TaktWidget/Info.plist", "APPLICATION_EXTENSION_API_ONLY": "YES",
    "LD_RUNPATH_SEARCH_PATHS": "(\n\t\t\t\t\t\"$(inherited)\",\n\t\t\t\t\t\"@executable_path/Frameworks\",\n\t\t\t\t\t\"@executable_path/../../Frameworks\",\n\t\t\t\t)",
    # Live Activities need iOS 16.1; the app itself still runs on 16.0.
    "IPHONEOS_DEPLOYMENT_TARGET": "16.1",
    "MARKETING_VERSION": "1.0", "PRODUCT_BUNDLE_IDENTIFIER": "\"$(APP_BUNDLE_ID).widget\"", "PRODUCT_NAME": "TaktWidget",
    "SKIP_INSTALL": "YES", "SUPPORTED_PLATFORMS": "\"iphoneos iphonesimulator\"", "SUPPORTS_MACCATALYST": "NO",
    "TARGETED_DEVICE_FAMILY": "\"1,2\"", "SWIFT_EMIT_LOC_STRINGS": "NO",
    "\"EXCLUDED_ARCHS[sdk=iphonesimulator*]\"": "x86_64",
    # The App Group of «Последняя встреча»: with a paid account only, together with iCloud.
    "TAKT_ICLOUD": "NO",
    "CODE_SIGN_ENTITLEMENTS": "\"$(TAKT_WENTITLEMENTS_$(TAKT_ICLOUD))\"",
    "TAKT_WENTITLEMENTS_YES": "TaktWidget/Widget.entitlements",
    "TAKT_WENTITLEMENTS_NO": "\"\"",
}
cfg(PDBG, "Debug", proj(True)); cfg(PREL, "Release", proj(False)); cfg(TDBG, "Debug", tgt); cfg(TREL, "Release", tgt)
cfg(WDBG, "Debug", wtgt); cfg(WREL, "Release", wtgt)
w("/* End XCBuildConfiguration section */\n\n/* Begin XCConfigurationList section */\n")
for i, name, a, b in [(PCL, 'PBXProject "iosApp"', PDBG, PREL), (TCL, 'PBXNativeTarget "iosApp"', TDBG, TREL), (WCL, 'PBXNativeTarget "TaktWidget"', WDBG, WREL)]:
    w(f"\t\t{i} /* Build configuration list for {name} */ = {{\n\t\t\tisa = XCConfigurationList;\n\t\t\tbuildConfigurations = (\n\t\t\t\t{a} /* Debug */,\n\t\t\t\t{b} /* Release */,\n\t\t\t);\n\t\t\tdefaultConfigurationIsVisible = 0;\n\t\t\tdefaultConfigurationName = Release;\n\t\t}};\n")
w("/* End XCConfigurationList section */\n\t};\n\trootObject = " + P + " /* Project object */;\n}\n")
out = os.path.join(os.path.dirname(__file__), "..", "iosApp", "iosApp.xcodeproj", "project.pbxproj")
open(out, "w").write("".join(L))
print(out)
