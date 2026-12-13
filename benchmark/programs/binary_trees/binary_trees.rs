struct Node {
	left: Option<Box<Node>>,
	right: Option<Box<Node>>,
}

fn make(d: i32) -> Box<Node> {
	if d > 0 {
		Box::new(Node { left: Some(make(d - 1)), right: Some(make(d - 1)) })
	} else {
		Box::new(Node { left: None, right: None })
	}
}

fn check(n: &Node) -> i64 {
	match (&n.left, &n.right) {
		(Some(left), Some(right)) => 1 + check(left) + check(right),
		_ => 1,
	}
}

fn main() {
	let min_depth = 4;
	let max_depth = 16;
	let mut total = check(&make(max_depth + 1));
	let long_lived = make(max_depth);
	let mut d = min_depth;
	while d <= max_depth {
		let iterations = 1 << (max_depth - d + min_depth);
		let mut c: i64 = 0;
		for _ in 0..iterations {
			c += check(&make(d));
		}
		total += c;
		d += 2;
	}
	total += check(&long_lived);
	println!("{}", total);
}
