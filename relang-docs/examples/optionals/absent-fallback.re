fn read(value: !Int?): Int = value! catch 0
read(none)
// Error: RL3001
