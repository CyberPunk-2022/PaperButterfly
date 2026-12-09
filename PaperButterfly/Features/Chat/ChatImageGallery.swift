import ImageIO
import OSLog
import SwiftUI
import PaperButterflyCore

struct ChatImageGallery: View {
    let images: [ChatWebImage]
    let comparison: Bool
    let title: String?
    let note: String?
    @State private var selection = 0
    @State private var expandedSelection = 0
    @State private var expanded = false

    init(images: [ChatWebImage], comparison: Bool = false, title: String? = nil, note: String? = nil) {
        self.images = images
        self.comparison = comparison
        self.title = title
        self.note = note
    }

    var body: some View {
        ImageGallerySurface(title: title ?? AppLocalization.text(comparison ? "图片对比" : "图片"),
                            icon: "photo.on.rectangle", note: note) {
            if comparison && images.count == 2 {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 108), spacing: 10, alignment: .top)], spacing: 12) {
                    ForEach(images.indices, id: \.self) { index in
                        VStack(alignment: .leading, spacing: 8) {
                            preview(images[index], height: 148, index: index)
                            GallerySource(image: images[index])
                        }
                        .frame(maxWidth: .infinity, alignment: .topLeading)
                    }
                }
            } else {
                carousel
            }
        }
        .sheet(isPresented: $expanded, onDismiss: { selection = expandedSelection }) {
            NavigationStack {
                VStack(spacing: 12) {
                    GalleryPager(count: images.count, selection: $expandedSelection) { index in
                        GalleryPhoto(image: images[index], large: true)
                            .padding(.horizontal, 10)
                    }

                    if images.count > 1 {
                        GalleryPagination(count: images.count, selection: $expandedSelection)
                    }
                    if images.indices.contains(expandedSelection) {
                        GallerySource(image: images[expandedSelection])
                    }
                }
                .padding(12)
                .navigationTitle(AppLocalization.text("图片"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("关闭") { expanded = false }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var carousel: some View {
        Group {
            if images.count == 1, let image = images.first {
                preview(image)
            } else {
                GalleryPager(count: images.count, selection: $selection) { index in
                    preview(images[index])
                }
                .frame(height: 172)
            }
        }
        .overlay(alignment: .topTrailing) {
            Button {
                openPreview()
            } label: {
                Image(systemName: "arrow.up.left.and.arrow.down.right")
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
                    .background(.regularMaterial, in: Circle())
            }
            .buttonStyle(.plain)
            .padding(6)
            .accessibilityLabel("打开大图预览")
        }

        if images.count > 1 {
            GalleryPagination(count: images.count, selection: $selection)
        }

        if let image = images.indices.contains(selection) ? images[selection] : nil {
            GallerySource(image: image)
        }
    }

    private func preview(_ image: ChatWebImage, height: CGFloat = 172, index: Int? = nil) -> some View {
        Button {
            if let index { selection = index }
            openPreview()
        } label: {
            GalleryPhoto(image: image, large: false)
                .frame(height: height)
                .clipShape(RoundedRectangle(cornerRadius: 9))
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(image.title.map { AppLocalization.text("查看大图，{title}").replacingOccurrences(of: "{title}", with: $0) }
                            ?? AppLocalization.text("查看大图"))
    }

    private func openPreview() {
        expandedSelection = selection
        expanded = true
    }
}

private struct GalleryPager<Content: View>: View {
    let count: Int
    @Binding var selection: Int
    @ViewBuilder let content: (Int) -> Content

    var body: some View {
        let page = min(max(0, selection), count - 1)
        content(page)
            .id(page)
            .contentShape(Rectangle())
            .simultaneousGesture(DragGesture(minimumDistance: 18).onEnded { value in
                let x = value.translation.width
                let y = value.translation.height
                guard abs(x) >= 34, abs(x) > 1.5 * abs(y) else { return }
                selection = min(count - 1, max(0, page + (x < 0 ? 1 : -1)))
            })
    }
}

private struct GallerySource: View {
    let image: ChatWebImage

    var body: some View {
        let link = image.sourceURL.flatMap { ChatWebImage.sourceLink($0.absoluteString) }
            ?? ChatWebImage.secureURL(image.url.absoluteString)
        VStack(alignment: .leading, spacing: 4) {
            if let title = image.title, !title.isEmpty {
                Text(verbatim: title)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(2)
            }
            if let observation = image.caption {
                Text(verbatim: observation)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if let link, let host = link.host {
                Link(destination: link) {
                    Label(host, systemImage: image.sourceURL != nil ? "arrow.up.right.square" : "link")
                        .font(.footnote)
                        .lineLimit(1)
                }
                .accessibilityLabel(AppLocalization.text(image.sourceURL != nil ? "打开图片来源，{host}" : "打开图片链接，{host}")
                    .replacingOccurrences(of: "{host}", with: host))
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct GalleryPagination: View {
    let count: Int
    @Binding var selection: Int

    var body: some View {
        HStack(spacing: 8) {
            button("上一张图片", icon: "chevron.left", enabled: selection > 0) {
                withAnimation(.easeInOut(duration: 0.2)) { selection -= 1 }
            }
            Text("\(selection + 1) / \(count)")
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)
            button("下一张图片", icon: "chevron.right", enabled: selection + 1 < count) {
                withAnimation(.easeInOut(duration: 0.2)) { selection += 1 }
            }
        }
        .frame(maxWidth: .infinity)
    }

    private func button(_ label: String, icon: String, enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .accessibilityLabel(AppLocalization.text(label))
    }
}

private struct GalleryPhoto: View {
    let image: ChatWebImage
    let large: Bool
    @State private var bitmap: UIImage?
    @State private var failed = false

    var body: some View {
        GeometryReader { proxy in
            ZStack {
                Color.primary.opacity(0.06)

                if let bitmap {
                    Image(uiImage: bitmap)
                        .resizable()
                        .aspectRatio(contentMode: large || image.portraitFor != nil ? .fit : .fill)
                        .frame(width: proxy.size.width, height: proxy.size.height)
                        .clipped()
                        .accessibilityLabel(image.title ?? AppLocalization.text("图片"))
                } else if failed {
                    Label("图片加载失败", systemImage: "photo")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                } else {
                    ProgressView().accessibilityLabel("正在加载图片")
                }
            }
        }
        .task(id: image.url) {
            failed = false
            bitmap = GalleryImageLoader.cachedPreview(for: image)
            if bitmap != nil, !large { return }
            let orderedURLs = large ? [image.url, image.thumbnailURL] : [image.thumbnailURL, image.url]
            for url in uniqueImageURLs(orderedURLs) {
                if let decoded = try? await GalleryImageLoader.load(url, maximumEdge: large ? 1800 : 720), !Task.isCancelled {
                    bitmap = decoded
                    return
                }
                if Task.isCancelled { return }
            }
            failed = bitmap == nil
        }
    }
}

private func uniqueImageURLs(_ candidates: [URL?]) -> [URL] {
    var seen = Set<URL>()
    return candidates.compactMap { $0 }.filter { seen.insert($0).inserted }
}

enum GalleryImageLoader {
    private static let maxBytes = 8 * 1024 * 1024
    private static let referenceLog = Logger(subsystem: "com.xhyyxl.paperbutterfly", category: "ReferenceImage")
    private typealias Report = @Sendable (String) -> Void
    @MainActor private static let previews: NSCache<NSURL, NSData> = {
        let cache = NSCache<NSURL, NSData>()
        cache.totalCostLimit = 12 * 1024 * 1024
        return cache
    }()
    private static let session: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        configuration.urlCredentialStorage = nil
        configuration.timeoutIntervalForRequest = 8
        configuration.timeoutIntervalForResource = 12
        return URLSession(configuration: configuration)
    }()

    static func load(_ raw: URL, maximumEdge: Int) async throws -> UIImage {
        try await load(raw, maximumEdge: maximumEdge, using: session, report: nil)
    }

    private static func load(_ raw: URL, maximumEdge: Int, using transport: URLSession, report: Report?) async throws -> UIImage {
        guard let url = ChatWebImage.secureURL(raw.absoluteString) else {
            report?("reason=invalid_url")
            throw URLError(.badURL)
        }
        var request = URLRequest(url: url)
        request.setValue("image/avif,image/webp,image/*", forHTTPHeaderField: "Accept")
        var data = Data()
        do {
            let (stream, response) = try await transport.bytes(for: request, delegate: ImageRedirects(report: report))
            guard let response = response as? HTTPURLResponse else {
                report?("reason=non_http_response")
                throw URLError(.badServerResponse)
            }
            let mime = response.mimeType
            if let report {
                let mimeLabel = mime.flatMap { $0.range(of: #"^[a-zA-Z0-9.+_-]{1,32}/[a-zA-Z0-9.+_-]{1,48}$"#, options: .regularExpression) == nil ? nil : $0 }
                report("response_host=\(response.url?.host ?? "unknown") http_status=\(response.statusCode) mime=\(mimeLabel ?? "unknown") declared_bytes=\(response.expectedContentLength)")
            }
            guard (200...299).contains(response.statusCode) else {
                report?("reason=http_error")
                throw URLError(.cannotDecodeContentData)
            }
            guard response.expectedContentLength <= maxBytes else {
                report?("reason=download_too_large limit_bytes=\(maxBytes)")
                throw URLError(.dataLengthExceedsMaximum)
            }
            guard mime.map({ $0.hasPrefix("image/") && $0 != "image/svg+xml" || $0 == "application/octet-stream" }) ?? true else {
                report?("reason=invalid_mime")
                throw URLError(.cannotDecodeContentData)
            }
            for try await byte in stream {
                guard data.count < maxBytes else {
                    report?("reason=download_too_large limit_bytes=\(maxBytes)")
                    throw URLError(.dataLengthExceedsMaximum)
                }
                data.append(byte)
            }
        } catch let error as URLError {
            switch error.code {
            case .cannotDecodeContentData, .dataLengthExceedsMaximum, .badServerResponse: break
            case .timedOut: report?("reason=timeout")
            case .cancelled: report?("reason=cancelled")
            default: report?("reason=network_error url_error=\(error.code.rawValue)")
            }
            throw error
        }

        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maximumEdge
        ]
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = props[kCGImagePropertyPixelWidth] as? Double, let height = props[kCGImagePropertyPixelHeight] as? Double,
              width > 0, height > 0 else {
            report?("reason=decode_failed bytes=\(data.count)")
            throw URLError(.cannotDecodeContentData)
        }
        guard width * height <= 50_000_000 else {
            report?("reason=too_many_pixels width=\(width) height=\(height)")
            throw URLError(.cannotDecodeContentData)
        }
        guard let thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
            report?("reason=decode_failed bytes=\(data.count) width=\(width) height=\(height)")
            throw URLError(.cannotDecodeContentData)
        }
        return UIImage(cgImage: thumbnail)
    }

    @MainActor
    static func displayable(_ candidates: [ChatWebImage], count: Int, transport: URLSession? = nil) async throws -> [ChatWebImage] {
        var result: [ChatWebImage] = []
        for start in stride(from: 0, to: candidates.count, by: 3) {
            let batch = candidates[start..<min(start + 3, candidates.count)]
            let valid = try await withThrowingTaskGroup(of: (Int, Bool).self) { group in
                for index in batch.indices {
                    let image = candidates[index]
                    group.addTask { try await (index, previewBytes(for: image, using: transport) != nil) }
                }
                var indices: [Int] = []
                for try await (index, isValid) in group where isValid { indices.append(index) }
                return indices.sorted().map { candidates[$0] }
            }
            result.append(contentsOf: valid)
            if result.count >= count { break }
        }
        return Array(result.prefix(count))
    }

    @MainActor
    static func cachedPreview(for image: ChatWebImage) -> UIImage? {
        previews.object(forKey: image.url as NSURL).flatMap { UIImage(data: $0 as Data) }
    }

    @MainActor
    static func previewBytes(for image: ChatWebImage, using transport: URLSession?) async throws -> Data? {
        if let cached = previews.object(forKey: image.url as NSURL) { return cached as Data }
        guard let bytes = try await sample(urls: [image.thumbnailURL, image.url], minimumEdge: 40, using: transport ?? session,
                                           referenceTrace: UUID().uuidString, originalURL: image.url, purpose: "display") else { return nil }
        previews.setObject(bytes as NSData, forKey: image.url as NSURL, cost: bytes.count)
        return bytes
    }

    @MainActor
    static func sample(for image: ChatWebImage, logReference: Bool = false, transport: URLSession? = nil) async throws -> Data? {
        let trace = logReference ? UUID().uuidString : nil
        if let cached = previews.object(forKey: image.url as NSURL) {
            if let trace { referenceLog.info("trace=\(trace, privacy: .public) result=cache_hit jpeg_bytes=\(cached.length)") }
            return cached as Data
        }
        return try await sample(urls: [image.url, image.thumbnailURL], using: transport ?? session,
                                referenceTrace: trace, originalURL: image.url)
    }

    private static func sample(urls: [URL?], minimumEdge: CGFloat = 1, using transport: URLSession = session,
                               referenceTrace: String? = nil, originalURL: URL? = nil, purpose: String = "creation") async throws -> Data? {
        for url in uniqueImageURLs(urls) {
            let report: Report?
            if let referenceTrace {
                let variant = url == originalURL ? "original" : "thumbnail"
                let host = url.host ?? "unknown"
                report = { detail in
                    referenceLog.info("trace=\(referenceTrace, privacy: .public) purpose=\(purpose, privacy: .public) variant=\(variant, privacy: .public) host=\(host, privacy: .public) \(detail, privacy: .public)")
                }
            } else {
                report = nil
            }
            guard let bitmap = try? await load(url, maximumEdge: 720, using: transport, report: report) else {
                try Task.checkCancellation()
                continue
            }
            guard min(bitmap.size.width, bitmap.size.height) >= minimumEdge else {
                report?("reason=too_small width=\(bitmap.size.width) height=\(bitmap.size.height) minimum_edge=\(minimumEdge)")
                continue
            }
            for quality: CGFloat in [0.72, 0.55] {
                if let bytes = bitmap.jpegData(compressionQuality: quality), bytes.count <= 180 * 1024 {
                    report?("result=readable width=\(bitmap.size.width) height=\(bitmap.size.height) jpeg_bytes=\(bytes.count)")
                    return bytes
                }
            }
            report?("reason=jpeg_encode_failed_or_too_large limit_bytes=\(180 * 1024)")
        }
        if let referenceTrace { referenceLog.info("trace=\(referenceTrace, privacy: .public) result=no_readable_image") }
        return nil
    }

    private final class ImageRedirects: NSObject, URLSessionTaskDelegate, Sendable {
        let report: Report?

        init(report: Report?) { self.report = report }

        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest) async -> URLRequest? {
            guard let url = request.url, ChatWebImage.secureURL(url.absoluteString) != nil else {
                report?("reason=redirect_rejected http_status=\(response.statusCode)")
                return nil
            }
            return request
        }
    }
}

private struct ImageGallerySurface<Content: View>: View {
    let title: String
    let icon: String
    let note: String?
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Label {
                Text(verbatim: title).font(.headline)
            } icon: {
                Image(systemName: icon)
                    .foregroundStyle(.tint)
                    .accessibilityHidden(true)
            }
            .accessibilityAddTraits(.isHeader)

            content()

            if let note {
                Text(verbatim: note)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14))
        .overlay {
            RoundedRectangle(cornerRadius: 14)
                .strokeBorder(Color.primary.opacity(0.09), lineWidth: 1)
                .allowsHitTesting(false)
        }
    }
}
