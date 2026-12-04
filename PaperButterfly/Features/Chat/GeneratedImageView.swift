import ImageIO
import Photos
import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct GeneratedImageView: View {
    let url: URL
    @State private var picture: Picture?
    @State private var preview = false
    @State private var sharing: Picture?
    @State private var notice: String?
    @State private var failed = false

    var body: some View {
        Group {
            if let picture {
                Button { preview = true } label: {
                    Image(uiImage: picture.image)
                        .resizable()
                        .scaledToFit()
                        .frame(maxHeight: 440)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("生成的图片")
                .accessibilityHint("轻点查看大图，长按保存或分享")
                .contextMenu {
                    Button("保存到相册", systemImage: "arrow.down.to.line") { save(picture) }
                    Button("分享图片", systemImage: "square.and.arrow.up") { sharing = picture }
                }
            } else if failed {
                Label("图片暂时无法打开", systemImage: "photo")
            } else {
                ProgressView().accessibilityLabel("正在加载生成的图片")
            }
        }
        .task(id: url) { await load() }
        .fullScreenCover(isPresented: $preview) {
            if let picture {
                ZStack(alignment: .topTrailing) {
                    Color.black.ignoresSafeArea()
                    ZoomedGeneratedImage(image: picture.image)
                    Button { preview = false } label: {
                        Image(systemName: "xmark")
                            .frame(width: 44, height: 44)
                            .background(.white.opacity(0.15), in: Circle())
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(.white)
                    .padding(12)
                    .accessibilityLabel("关闭大图")
                }
            }
        }
        .sheet(item: $sharing) { item in GeneratedImageShareSheet(file: item.file) }
        .alert(notice ?? "", isPresented: Binding(get: { notice != nil }, set: { if !$0 { notice = nil } })) {
            Button("好", role: .cancel) {}
        }
    }

    private struct Picture: Identifiable {
        let image: UIImage
        let file: URL
        var id: URL { file }
    }

    private func load() async {
        picture = nil
        failed = false
        do {
            let file: URL
            if url.isFileURL {
                file = url
            } else {
                let (temporary, response) = try await URLSession.shared.download(from: url)
                defer { try? FileManager.default.removeItem(at: temporary) }
                guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                      let size = try temporary.resourceValues(forKeys: [.fileSizeKey]).fileSize,
                      (1...150 * 1024 * 1024).contains(size) else { throw URLError(.cannotDecodeContentData) }
                file = try Self.shareableFile(from: temporary, copy: true)
            }
            guard let image = UIImage(contentsOfFile: file.path) else { throw URLError(.cannotDecodeContentData) }
            let shareable = url.isFileURL ? try Self.shareableFile(from: file) : file
            try Task.checkCancellation()
            picture = Picture(image: image, file: shareable)
        } catch {
            if !Task.isCancelled { failed = true }
        }
    }

    private static func shareableFile(from source: URL, copy: Bool = false) throws -> URL {
        guard let image = CGImageSourceCreateWithURL(source as CFURL, nil), let type = CGImageSourceGetType(image) else {
            throw URLError(.cannotDecodeContentData)
        }
        let fileExtension = UTType(type as String)?.preferredFilenameExtension ?? "png"
        if !copy, source.pathExtension.lowercased() == fileExtension { return source }
        let destination = FileManager.default.temporaryDirectory
            .appendingPathComponent("PaperButterfly-\(UUID().uuidString)").appendingPathExtension(fileExtension)
        try FileManager.default.copyItem(at: source, to: destination)
        return destination
    }

    private func save(_ picture: Picture) {
        let file = picture.file
        Task {
            let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
            guard status == .authorized || status == .limited else {
                notice = "请在系统设置中允许纸蝴蝶向相册添加照片。"
                return
            }
            do {
                try await PHPhotoLibrary.shared().performChanges { @Sendable in
                    PHAssetCreationRequest.forAsset().addResource(with: .photo, fileURL: file, options: nil)
                }
                notice = "图片已保存到相册。"
            } catch {
                notice = "保存图片失败。\(error.localizedDescription)"
            }
        }
    }
}

private struct GeneratedImageShareSheet: UIViewControllerRepresentable {
    let file: URL

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [file], applicationActivities: nil)
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}

private struct ZoomedGeneratedImage: UIViewRepresentable {
    let image: UIImage

    func makeUIView(context: Context) -> ZoomView { ZoomView(image: image) }

    func updateUIView(_ view: ZoomView, context: Context) {}

    final class ZoomView: UIScrollView, UIScrollViewDelegate {
        private let photo: UIImageView
        private var viewport: CGSize = .zero

        init(image: UIImage) {
            photo = UIImageView(image: image)
            super.init(frame: .zero)
            photo.contentMode = .scaleAspectFit
            addSubview(photo)
            delegate = self
            minimumZoomScale = 1
            maximumZoomScale = 5
            showsHorizontalScrollIndicator = false
            showsVerticalScrollIndicator = false
            let doubleTap = UITapGestureRecognizer(target: self, action: #selector(toggleZoom(_:)))
            doubleTap.numberOfTapsRequired = 2
            addGestureRecognizer(doubleTap)
            accessibilityLabel = "大图预览"
        }

        required init?(coder: NSCoder) { return nil }

        override func layoutSubviews() {
            super.layoutSubviews()
            if viewport != bounds.size {
                viewport = bounds.size
                setZoomScale(1, animated: false)
                photo.frame = CGRect(origin: .zero, size: viewport)
                contentSize = viewport
            }
        }

        func viewForZooming(in scrollView: UIScrollView) -> UIView? { photo }

        @objc private func toggleZoom(_ recognizer: UITapGestureRecognizer) {
            if zoomScale > minimumZoomScale {
                setZoomScale(minimumZoomScale, animated: true)
            } else {
                let point = recognizer.location(in: photo)
                let size = CGSize(width: bounds.width / 2.5, height: bounds.height / 2.5)
                zoom(to: CGRect(x: point.x - size.width / 2, y: point.y - size.height / 2,
                                width: size.width, height: size.height), animated: true)
            }
        }
    }
}
