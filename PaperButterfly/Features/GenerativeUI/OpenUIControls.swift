import SwiftUI

extension EnvironmentValues {
  @Entry var openUISend: ((String) -> Void)? = nil
}

// Keep the editable spelling while focused so typing a minus sign or decimal separator works.
struct OpenUIInput: View {
  let props: [String: Any]
  let multiline: Bool
  let update: (Any) -> Void
  @State private var draft: String?
  @FocusState private var focused: Bool
  @State private var touched = false
  private var numeric: Bool {
    props["type"] as? String == "number" || (props["type"] == nil && props["value"] is NSNumber)
  }
  private var stored: String {
    (props["value"] as? NSNumber)?.stringValue ?? props["value"] as? String ?? ""
  }
  var body: some View {
    VStack(alignment: .leading, spacing: 5) {
      if let label = props["label"] as? String { Text(label).font(.subheadline) }
      TextField(
        props["placeholder"] as? String ?? "",
        text: Binding(
          get: { draft ?? stored },
          set: { raw in
            let text = String(raw.prefix(1000))
            draft = text
            if !numeric {
              update(text)
              return
            }
            if text.trimmingCharacters(in: .whitespaces).isEmpty {
              update(NSNull())
              return
            }
            if let number = Double(text.replacingOccurrences(of: ",", with: "")), number.isFinite,
              abs(number) <= 1e15
            {
              update(number)
            }
          }), axis: multiline ? .vertical : .horizontal
      )
      .keyboardType(numeric ? .numbersAndPunctuation : .default)
      .lineLimit(
        multiline ? max(1, min(24, props["rows"] as? Int ?? 3)) : 1, reservesSpace: multiline
      )
      .focused($focused).textFieldStyle(.roundedBorder)
      .onChange(of: focused) { _, f in
        if !f {
          draft = nil
          touched = true
        }
      }
      .onChange(of: stored) { _, s in
        if !focused
          || (numeric
            && draft.flatMap { Double($0.replacingOccurrences(of: ",", with: "")) } != Double(s))
        {
          draft = nil
        }
      }
      if touched, let error = props["error"] as? String {
        Text(error).font(.caption).foregroundStyle(.red)
      }
    }
  }
}

struct OpenUIFlow: Layout {
  var gap: CGFloat
  var align = "center"
  var justify = "start"
  var wrap = true
  var maxLines: Int? = nil
  private func lines(_ width: CGFloat, _ views: Subviews) -> [[(Int, CGSize)]] {
    var lines = [[(Int, CGSize)]]()
    var row = [(Int, CGSize)]()
    var used: CGFloat = 0
    for (i, view) in views.enumerated() {
      let ideal = view.sizeThatFits(.unspecified)
      let size = ideal.width > width ? view.sizeThatFits(.init(width: width, height: nil)) : ideal
      if wrap && !row.isEmpty && used + gap + size.width > width {
        lines.append(row)
        row = []
        used = 0
      }
      used += (row.isEmpty ? 0 : gap) + size.width
      row.append((i, size))
    }
    if !row.isEmpty { lines.append(row) }
    return maxLines.map { Array(lines.prefix(max(1, $0))) } ?? lines
  }
  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
    let rows = lines(proposal.width ?? .infinity, subviews)
    var intrinsic: CGFloat = 0
    var height = CGFloat(max(0, rows.count - 1)) * gap
    for row in rows {
      let width = row.reduce(CGFloat.zero) { $0 + $1.1.width }
      let spacing = CGFloat(max(0, row.count - 1)) * gap
      intrinsic = max(intrinsic, width + spacing)
      height += row.map { $0.1.height }.max() ?? 0
    }
    return CGSize(width: proposal.width ?? intrinsic, height: height)
  }
  func placeSubviews(
    in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()
  ) {
    var y = bounds.minY
    let visible = lines(bounds.width, subviews)
    let placed = Set(visible.flatMap { $0.map { $0.0 } })
    for i in subviews.indices where !placed.contains(i) {
      subviews[i].place(
        at: .init(x: bounds.minX, y: bounds.maxY + 1), anchor: .topLeading, proposal: .zero)
    }
    for row in visible {
      let h = row.map { $0.1.height }.max() ?? 0
      let used = row.reduce(CGFloat.zero) { $0 + $1.1.width }
      let gaps = CGFloat(max(0, row.count - 1)) * gap
      let free = max(0, bounds.width - used - gaps)
      var x = bounds.minX + (justify == "center" ? free / 2 : justify == "end" ? free : 0)
      let spacing =
        gap + (justify == "between" && row.count > 1 ? free / CGFloat(row.count - 1) : 0)
      for (i, size) in row {
        let offset =
          align == "end" ? h - size.height : align == "center" ? (h - size.height) / 2 : 0
        subviews[i].place(
          at: .init(x: x, y: y + offset), anchor: .topLeading,
          proposal: .init(width: size.width, height: align == "stretch" ? h : size.height))
        x += size.width + spacing
      }
      y += h + gap
    }
  }
}

struct OpenUIActionStyle: ButtonStyle {
  var variant: String, tint: Color, size: String, block: Bool
  func makeBody(configuration: Configuration) -> some View {
    configuration.label.font(size == "sm" ? .footnote : size == "lg" ? .headline : .subheadline)
      .frame(maxWidth: block ? .infinity : nil).padding(.horizontal, size == "sm" ? 9 : 14).padding(
        .vertical, size == "sm" ? 5 : size == "lg" ? 12 : 8
      )
      .foregroundStyle(variant == "solid" ? Color.white : tint)
      .background(
        variant == "solid" ? tint : variant == "soft" ? tint.opacity(0.13) : .clear,
        in: RoundedRectangle(cornerRadius: 9)
      )
      .overlay { if variant == "outline" { RoundedRectangle(cornerRadius: 9).strokeBorder(tint) } }
      .opacity(configuration.isPressed ? 0.65 : 1)
  }
}
