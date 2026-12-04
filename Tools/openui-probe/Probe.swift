import Foundation
import JavaScriptCore

enum ProbeError: Error {
    case javascript(String)
    case missingResult
    case unknownFields(String)
}

func requireValue(_ value: JSValue?, in context: JSContext) throws -> JSValue {
    if let exception = context.exception {
        throw ProbeError.javascript(exception.toString() ?? "Unknown JavaScript exception")
    }
    guard let value, !value.isUndefined else { throw ProbeError.missingResult }
    return value
}

#if CATALOG
func checkComponents(_ value: Any) throws {
    if let items = value as? [Any] {
        for item in items { try checkComponents(item) }
    } else if let object = value as? [String: Any] {
        if let name = object["name"] as? String, let props = object["props"] as? [String: Any] {
            guard let component = OpenUIComponent(rawValue: name),
                  Set(props.keys).isSubset(of: component.fields.ordered),
                  component.fields.required.isSubset(of: props.keys) else {
                throw ProbeError.unknownFields(name)
            }
        }
        for item in object.values { try checkComponents(item) }
    }
}
#endif

do {
    let checkCatalog = CommandLine.arguments.count == 4 && CommandLine.arguments.last == "catalog"
    guard CommandLine.arguments.count == 3 || checkCatalog else {
        FileHandle.standardError.write(Data("Usage: OpenUIProbe <bundle.js> <program.openui>\n".utf8))
        exit(2)
    }
    let bundle = try String(contentsOfFile: CommandLine.arguments[1], encoding: .utf8)
    let program = try String(contentsOfFile: CommandLine.arguments[2], encoding: .utf8)
    guard let context = JSContext() else { throw ProbeError.missingResult }
    context.evaluateScript(bundle)
    if let exception = context.exception {
        throw ProbeError.javascript(exception.toString() ?? "Bundle evaluation failed")
    }
    let probe = try requireValue(context.objectForKeyedSubscript("OpenUIProbe"), in: context)
    let result = try requireValue(probe.invokeMethod("run", withArguments: [program]), in: context)
    guard let json = result.toString() else { throw ProbeError.missingResult }
    #if CATALOG
    if checkCatalog {
        try checkComponents(JSONSerialization.jsonObject(with: Data(json.utf8)))
    }
    #endif
    print(json)
} catch {
    FileHandle.standardError.write(Data("OpenUI probe failed: \(error)\n".utf8))
    exit(1)
}
