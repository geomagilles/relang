type Greeting { message: String }

fn greet(name: String): Greeting {
    return Greeting(message: "Hello, $name");
}

let greeting = greet("ReLang");
greeting.message
// Result: Hello, ReLang
