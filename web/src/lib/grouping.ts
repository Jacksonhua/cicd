import type { ConfigAnchor, ConfigOutput, PreviewFile } from '../api/types'

function bySortThenId(a: ConfigOutput, b: ConfigOutput): number {
  return a.sort - b.sort || a.id - b.id
}

export function groupByAnchor(outputs: ConfigOutput[]): Record<ConfigAnchor, ConfigOutput[]> {
  const groups: Record<ConfigAnchor, ConfigOutput[]> = { DEPLOY: [], BUILD: [] }
  outputs.forEach((output) => groups[output.anchor].push(output))
  groups.DEPLOY.sort(bySortThenId)
  groups.BUILD.sort(bySortThenId)
  return groups
}

export function groupPreviewFiles(files: PreviewFile[]): Record<ConfigAnchor, PreviewFile[]> {
  const groups: Record<ConfigAnchor, PreviewFile[]> = { DEPLOY: [], BUILD: [] }
  files.forEach((file) => groups[file.anchor].push(file))
  return groups
}
