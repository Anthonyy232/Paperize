require "yaml"

def fields(node)
  node.children.each_slice(2).to_h { |key, value| [key.value, value] }
end

def check_pin(path, lines, ref)
  return if ref.value.start_with?("./")

  version = lines[ref.end_line][ref.end_column..].strip
  return if ref.value.match?(/@[0-9a-f]{40}\z/) && version.match?(/\A# v\d+\.\d+\.\d+\z/)

  abort "#{path}:#{ref.start_line + 1}: pin #{ref.value} to a full commit SHA followed by its version"
end

workflows = Dir[".github/workflows/*.{yml,yaml}"]
actions = Dir[".github/actions/**/action.{yml,yaml}"]
abort "Missing workflows or local actions" if workflows.empty? || actions.empty?

(workflows + actions).each do |path|
  lines = File.readlines(path, encoding: "UTF-8")
  root = fields(YAML.parse(lines.join, filename: path).root)
  jobs = workflows.include?(path) ? fields(root.fetch("jobs")) : { "runs" => root.fetch("runs") }

  jobs.each do |name, node|
    job = fields(node)
    if job.key?("uses")
      check_pin(path, lines, job.fetch("uses"))
      next
    end

    if job.key?("runs-on") && job["timeout-minutes"]&.value !~ /\A[1-9]\d*\z/
      abort "#{path}:#{node.start_line + 1}: #{name} needs a positive timeout-minutes"
    end
    job.fetch("steps").children.each do |step|
      ref = fields(step)["uses"]
      check_pin(path, lines, ref) if ref
    end
  end
end
