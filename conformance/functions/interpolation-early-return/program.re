fn choose(useFirst: Bool): Int {
    "${if useFirst { return 1 } else { return 2 }}${if true { return 3 } else { return 4 }}"
}
"${choose(true)}/${choose(false)}"
