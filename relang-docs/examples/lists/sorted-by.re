type Job { name: String, priority: Int }
let jobs = [Job("A", 2), Job("B", 1), Job("C", 2)]
var visits = ""
let ordered = jobs.sortedBy {
    visits = visits + it.name
    await timer(0ms)
    it.priority
}
visits + "/" + ordered[0].name + ordered[1].name + ordered[2].name
// After 3 resumes: ABC/BAC
