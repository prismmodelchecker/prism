# Code style

## Java version

PRISM's Java code must compile with Java 11: the build uses `javac --release 11`,
so features from later versions of Java can't be used.
Earlier versions of PRISM assumed: Java 9 (up to 4.10.1), Java 8 (up to 4.6), Java 7 (up to 4.3.1) and Java 6 (up to 4.2).

## Formatting

Most of PRISM's more recent Java code follows a consistent formatting style, applied with Eclipse's automatic formatter.
Its configuration is [`prism/etc/prism-eclipse-formatter.xml`](../../prism/etc/prism-eclipse-formatter.xml),
which Eclipse and IntelliJ IDEA can both import:

- **Eclipse:** in the preferences, under "Java | Code Style | Formatter".
- **IntelliJ IDEA:** in the settings, under "Editor | Code Style | Java", with "Import Scheme | Eclipse XML Profile".

Code is indented with tabs, and braces of classes and methods go on their own lines.
Here's an example of the style:

```java
/**
* Indentation
*/
class Example
{
	int[] myArray = { 1, 2, 3, 4, 5, 6 };
	int theInt = 1;
	String someString = "Hello";
	double aDouble = 3.0;

	void foo(int a, int b, int c, int d, int e, int f)
	{
		switch (a) {
		case 0:
			Other.doFoo();
			break;
		default:
			Other.doBaz();
		}
	}

	void bar(List v)
	{
		for (int i = 0; i < 10; i++) {
			v.add(new Integer(i));
		}
	}
}

enum MyEnum {
	UNDEFINED(0) {
		void foo()
		{
		}
	}
}

@interface MyAnnotation {
	int count() default 1;
}
```

Format the code you change, but don't reformat other code in the same change: it makes the change harder to review.

## Conventions

- Keep changes focused: a fix or feature, without unrelated refactoring.
- Follow the style and naming of the code around you.
- Avoid new dependencies (libraries) unless they are needed: each one has to be included in PRISM's distributions.
- Document public methods with Javadoc comments, including, for MTBDD code, which arguments are dereferenced
  (see [Symbolic engines](SymbolicEngines.md#reference-counting)).
