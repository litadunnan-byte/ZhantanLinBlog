export function imageSize(label: string) {
  const suffix = /\|(\d+)$/.exec(label)
  const width = Number(suffix?.[1])
  return suffix && Number.isSafeInteger(width) && width > 0
    ? { alt: label.slice(0, suffix.index), width }
    : { alt: label, width: undefined }
}

export function applyImageWidth(img: HTMLImageElement) {
  const { alt, width } = imageSize(img.alt)
  if (width) {
    img.alt = alt
    img.width = width
  }
}
