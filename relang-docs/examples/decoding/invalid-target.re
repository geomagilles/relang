type Jobs { pending: [*Int] }
json("{}") as? Jobs
// Error: RL2022
