import Foundation

/// El borrador normalizado de una aprobación (`metadata.preview` del interrupt): la misma tarjeta en la web,
/// iOS y Android sin conocer cada herramienta. Todo opcional: sin él queda la tarjeta de siempre.
public struct ApprovalPreview: Equatable, Sendable {
    /// email | message | payment | purchase | publish | delete | schedule | calendar | database | generic
    public var kind: String
    /// Encabezado: «Correo», «Link de pago», «Sitio»…
    public var label: String
    /// Verbo del botón que aprueba: «Enviar», «Cobrar», «Publicar»…
    public var verb: String
    public var fields: [Field]
    /// El texto largo (cuerpo del correo, mensaje). La tarjeta lo recorta con «Ver todo».
    public var body: String?

    public struct Field: Equatable, Sendable, Hashable {
        public var label: String
        public var value: String
        public init(label: String, value: String) { self.label = label; self.value = value }
    }

    /// Desde el JSON de `metadata.preview`; nil si no viene o no trae lo mínimo.
    public init?(json: Any?) {
        guard let d = json as? [String: Any],
              let label = d["label"] as? String, !label.isEmpty else { return nil }
        kind = d["kind"] as? String ?? "generic"
        self.label = label
        verb = (d["verb"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "Aprobar"
        fields = (d["fields"] as? [[String: Any]] ?? []).compactMap { f in
            guard let l = f["label"] as? String, let v = f["value"] as? String, !v.isEmpty else { return nil }
            return Field(label: l, value: v)
        }
        body = (d["body"] as? String).flatMap { $0.isEmpty ? nil : $0 }
    }

    public init(kind: String, label: String, verb: String, fields: [Field], body: String? = nil) {
        self.kind = kind; self.label = label; self.verb = verb; self.fields = fields; self.body = body
    }
}
