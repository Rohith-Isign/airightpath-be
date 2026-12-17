package com.rightpath.service.learning.practice;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The practice hub's syllabus: subjects and their topics, ordered Basic →
 * Intermediate → Advanced.
 *
 * <p>The syllabus is curated here, not generated, on purpose: every candidate
 * walks the same well-ordered path, topic keys are stable (progress is stored
 * against them), and a bad AI answer can never produce a missing or duplicate
 * chapter. Only the questions inside a topic are generated, per candidate.</p>
 *
 * <p>Adding a topic is safe at any time; renaming a key orphans the questions
 * generated under the old key, so keys never change once released.</p>
 */
public final class PracticeCatalog {

    public enum Level {
        BASIC, INTERMEDIATE, ADVANCED
    }

    /**
     * @param key          stable id stored with progress
     * @param title        chapter title shown to the candidate
     * @param level        where it sits on the path
     * @param focus        what the generated questions must cover; sent to the model
     */
    public record Topic(String key, String title, Level level, String focus) {
    }

    /**
     * @param key           stable id
     * @param title         display name
     * @param tagline       one line under the title
     * @param why           why employers ask for it; shown to freshers on the skill map
     * @param essential     part of the core most fresher hiring processes test
     * @param languages     languages a coding answer may be written in (the first is the default);
     *                      empty for a concept subject, which is practised with MCQs only
     * @param keywords      lower-case words that link the subject to a skill in the candidate's results
     * @param topics        the path, in study order
     */
    public record Subject(String key, String title, String tagline, String why, boolean essential,
            List<String> languages, List<String> keywords, List<Topic> topics) {

        /** Concept subjects (aptitude, SQL theory, CS fundamentals, web basics) have no coding problems. */
        public boolean hasCoding() {
            return !languages.isEmpty();
        }

        public Optional<Topic> topic(String topicKey) {
            return topics.stream().filter(t -> t.key().equals(topicKey)).findFirst();
        }

        /** The language the hidden reference solutions are written in. */
        public String referenceLanguage() {
            return languages.isEmpty() ? null : languages.get(0);
        }
    }

    /**
     * How the skill map groups subjects. Any subject not listed is a programming language.
     * Order of the groups is decided by the client.
     */
    private static final java.util.Map<String, String> TRACKS = java.util.Map.ofEntries(
            java.util.Map.entry("dsa", "CORE"), java.util.Map.entry("aptitude", "CORE"),
            java.util.Map.entry("sql", "BACKEND"), java.util.Map.entry("cs-core", "CORE"),
            java.util.Map.entry("web", "FRONTEND"), java.util.Map.entry("typescript", "FRONTEND"),
            java.util.Map.entry("react", "FRONTEND"), java.util.Map.entry("node", "BACKEND"),
            java.util.Map.entry("spring", "BACKEND"), java.util.Map.entry("mongodb", "BACKEND"),
            java.util.Map.entry("git", "TOOLS"), java.util.Map.entry("devops", "TOOLS"),
            java.util.Map.entry("hr", "INTERVIEW"));

    /** CORE, LANGUAGE, FRONTEND, BACKEND, TOOLS or INTERVIEW. */
    public static String track(String subjectKey) {
        return TRACKS.getOrDefault(subjectKey, "LANGUAGE");
    }

    private static final List<String> ALL_LANGUAGES = List.of("java", "python", "cpp", "c", "javascript");

    private static Topic basic(String key, String title, String focus) {
        return new Topic(key, title, Level.BASIC, focus);
    }

    private static Topic mid(String key, String title, String focus) {
        return new Topic(key, title, Level.INTERMEDIATE, focus);
    }

    private static Topic adv(String key, String title, String focus) {
        return new Topic(key, title, Level.ADVANCED, focus);
    }

    public static final List<Subject> SUBJECTS = List.of(
            new Subject("java", "Java", "From your first program to streams and threads.",
                    "Most fresher developer roles (service and product companies) test Java and OOP in the coding round and interview.", true, List.of("java"),
                    List.of("java", "core java", "oop", "object oriented", "jvm", "collections"),
                    List.of(
                            basic("java-intro", "Java basics: JDK, JVM and your first program",
                                    "JDK vs JRE vs JVM, compilation to bytecode, main method, System.out, Scanner input"),
                            basic("java-variables", "Variables, data types and type casting",
                                    "primitive types, ranges, widening and narrowing casts, literals, var"),
                            basic("java-operators", "Operators and expressions",
                                    "arithmetic, relational, logical, bitwise, ternary operators, precedence, integer division"),
                            basic("java-conditions", "Conditions: if-else and switch",
                                    "if, else-if ladders, nested conditions, switch on int and String"),
                            basic("java-loops", "Loops: for, while and do-while",
                                    "counting loops, break, continue, nested loops, patterns, digit loops"),
                            basic("java-arrays", "Arrays",
                                    "1D and 2D arrays, traversal, min/max, sum, reversing, searching"),
                            basic("java-strings", "Strings and StringBuilder",
                                    "String immutability, common methods, comparison with equals, StringBuilder, char handling"),
                            basic("java-methods", "Methods: parameters and return types",
                                    "void and returning methods, parameters, overloading, static methods, pass-by-value"),
                            mid("java-classes", "Classes, objects and constructors",
                                    "fields, objects, default and parameterized constructors, constructor overloading"),
                            mid("java-static-this", "static, this and constructor chaining",
                                    "static vs instance members, this keyword, this() chaining, copy constructors"),
                            mid("java-inheritance", "Inheritance and method overriding",
                                    "single, multilevel and hierarchical inheritance, super, overriding rules"),
                            mid("java-polymorphism", "Polymorphism, abstraction and interfaces",
                                    "runtime polymorphism, abstract classes, interfaces, default methods"),
                            mid("java-exceptions", "Exception handling",
                                    "try-catch-finally, checked vs unchecked, throw, throws, custom exceptions"),
                            mid("java-collections", "Collections: List, Set and Map",
                                    "ArrayList, LinkedList, HashSet, TreeSet, HashMap, iteration, frequency counting"),
                            adv("java-generics", "Generics",
                                    "generic classes and methods, bounded types, wildcards"),
                            adv("java-streams", "Lambdas and the Streams API",
                                    "functional interfaces, lambdas, method references, map/filter/reduce, collectors"),
                            adv("java-recursion", "Recursion",
                                    "base case, recursive functions, factorial, fibonacci, recursion on arrays and strings"),
                            adv("java-threads", "Multithreading basics",
                                    "Thread vs Runnable, synchronized, race conditions, ExecutorService"))),

            new Subject("python", "Python", "Readable code, from basics to generators.",
                    "Asked for data, automation and backend roles; a fast language for coding rounds.", false, List.of("python"),
                    List.of("python", "django", "flask", "pandas"),
                    List.of(
                            basic("py-basics", "Python basics: print, input and variables",
                                    "print, input, variables, dynamic typing, comments, indentation"),
                            basic("py-types", "Data types and type conversion",
                                    "int, float, str, bool, None, int() and str() conversion, integer vs float division"),
                            basic("py-conditions", "Conditions",
                                    "if, elif, else, comparison chaining, logical operators, truthiness"),
                            basic("py-loops", "Loops",
                                    "for with range, while, break, continue, else on loops, nested loops, patterns"),
                            basic("py-strings", "Strings",
                                    "slicing, string methods, f-strings, immutability, iteration over characters"),
                            basic("py-lists", "Lists and tuples",
                                    "list operations, slicing, sorting, tuples, unpacking"),
                            basic("py-dicts", "Dictionaries and sets",
                                    "dict operations, iteration, counting, set operations"),
                            mid("py-functions", "Functions",
                                    "def, return, default and keyword arguments, *args, **kwargs, scope"),
                            mid("py-comprehensions", "Comprehensions",
                                    "list, dict and set comprehensions with conditions"),
                            mid("py-exceptions", "Exceptions",
                                    "try, except, else, finally, raising and custom exceptions"),
                            mid("py-oop", "Classes and objects",
                                    "__init__, instance and class attributes, methods, __str__"),
                            mid("py-inheritance", "Inheritance and polymorphism",
                                    "inheritance, super(), method overriding, duck typing"),
                            adv("py-iterators", "Iterators and generators",
                                    "iter, next, generator functions, yield, generator expressions"),
                            adv("py-decorators", "Decorators and closures",
                                    "closures, nested functions, decorators with arguments"),
                            adv("py-functional", "lambda, map, filter and sorting keys",
                                    "lambda, map, filter, sorted with key, zip, enumerate"),
                            adv("py-recursion", "Recursion",
                                    "base case, recursion on numbers, lists and strings, recursion limits"))),

            new Subject("javascript", "JavaScript", "The language of the web, run on Node.js.",
                    "Required for every frontend and full-stack role (React, Node).", false, List.of("javascript"),
                    List.of("javascript", "js", "es6", "ecmascript"),
                    List.of(
                            basic("js-basics", "JavaScript basics: let, const and output",
                                    "let, const, var, console.log, reading stdin in Node with readFileSync"),
                            basic("js-types", "Types and type coercion",
                                    "primitive types, typeof, == vs ===, truthy and falsy, Number and String conversion"),
                            basic("js-conditions", "Conditions and switch",
                                    "if-else, ternary, switch, logical operators, short-circuiting"),
                            basic("js-loops", "Loops",
                                    "for, while, for...of, for...in, break, continue"),
                            basic("js-strings", "Strings and template literals",
                                    "string methods, template literals, immutability, character codes"),
                            basic("js-arrays", "Arrays",
                                    "push, pop, slice, splice, indexOf, includes, sorting numbers correctly"),
                            basic("js-functions", "Functions and arrow functions",
                                    "declarations, expressions, arrow functions, default parameters, return"),
                            mid("js-array-methods", "map, filter and reduce",
                                    "map, filter, reduce, find, some, every, chaining"),
                            mid("js-objects", "Objects, destructuring and spread",
                                    "object literals, property access, destructuring, spread and rest"),
                            mid("js-scope", "Scope, hoisting and closures",
                                    "block scope, hoisting, closures, the temporal dead zone"),
                            mid("js-classes", "Classes and prototypes",
                                    "class syntax, constructor, extends, prototype chain, this"),
                            mid("js-errors", "Error handling",
                                    "try-catch-finally, throw, Error types"),
                            adv("js-async", "Promises and async/await",
                                    "event loop, promises, async/await, Promise.all, ordering of output"),
                            adv("js-higher-order", "Higher-order functions",
                                    "functions returning functions, currying, memoization"),
                            adv("js-recursion", "Recursion",
                                    "recursive functions, recursion on arrays, nested objects"))),

            new Subject("cpp", "C++", "Fast code, STL and object-oriented C++.",
                    "Common in coding rounds and competitive programming; expected for systems roles.", false, List.of("cpp"),
                    List.of("c++", "cpp", "stl"),
                    List.of(
                            basic("cpp-basics", "C++ basics: cin, cout and variables",
                                    "iostream, cin, cout, variables, data types"),
                            basic("cpp-conditions", "Conditions and switch",
                                    "if-else, switch, logical and relational operators"),
                            basic("cpp-loops", "Loops",
                                    "for, while, do-while, nested loops, patterns"),
                            basic("cpp-arrays", "Arrays and strings",
                                    "arrays, std::string, traversal, common string operations"),
                            basic("cpp-functions", "Functions",
                                    "functions, pass by value and by reference, overloading, default arguments"),
                            mid("cpp-pointers", "Pointers and references",
                                    "pointers, dereferencing, pointer arithmetic, references, new and delete"),
                            mid("cpp-classes", "Classes and objects",
                                    "classes, constructors, destructors, access specifiers"),
                            mid("cpp-inheritance", "Inheritance and virtual functions",
                                    "inheritance types, virtual functions, runtime polymorphism"),
                            mid("cpp-vector", "STL: vector and algorithms",
                                    "vector, sort, reverse, find, accumulate, iterators"),
                            mid("cpp-map-set", "STL: map, set and unordered_map",
                                    "map, set, unordered_map, frequency counting"),
                            adv("cpp-templates", "Templates",
                                    "function templates, class templates"),
                            adv("cpp-recursion", "Recursion",
                                    "recursive functions, recursion on arrays and strings"))),

            new Subject("dsa", "Problem Solving & DSA", "Patterns that crack coding rounds. Any language.",
                    "Every company coding round is problem solving: arrays, strings, hashing, recursion, DP.", true,
                    ALL_LANGUAGES,
                    List.of("algorithm", "data structure", "dsa", "problem solving", "coding", "logic"),
                    List.of(
                            basic("dsa-complexity", "Time and space complexity",
                                    "Big-O of loops and nested loops, common complexities, trade-offs"),
                            basic("dsa-number-logic", "Number logic: digits, primes, palindromes, Armstrong",
                                    "digit extraction, reverse number, prime check and range, palindrome, Armstrong, fibonacci series"),
                            basic("dsa-arrays", "Array basics and prefix sums",
                                    "traversal, max/min, second largest, rotation, prefix sums"),
                            basic("dsa-strings", "String manipulation",
                                    "reverse, palindrome, vowels count, character frequency, anagram check"),
                            mid("dsa-two-pointers", "Two pointers",
                                    "pair sum in sorted array, remove duplicates, reverse in place, merge sorted arrays"),
                            mid("dsa-sliding-window", "Sliding window",
                                    "fixed and variable window, max sum subarray of size k, longest substring without repeats"),
                            mid("dsa-hashing", "Hashing",
                                    "frequency maps, first non-repeating, two-sum with a map, grouping"),
                            mid("dsa-sorting-searching", "Sorting and binary search",
                                    "bubble, selection, insertion, merge sort ideas, binary search and its variants"),
                            mid("dsa-stack-queue", "Stacks and queues",
                                    "balanced brackets, next greater element, queue simulation"),
                            mid("dsa-recursion", "Recursion and backtracking",
                                    "subsets, permutations, power set, n-queens style reasoning"),
                            adv("dsa-greedy", "Greedy algorithms",
                                    "activity selection, coin change greedy, interval scheduling"),
                            adv("dsa-dp", "Dynamic programming",
                                    "climbing stairs, house robber, LIS, knapsack, grid paths, memoization vs tabulation"),
                            adv("dsa-graphs", "Graphs: BFS and DFS",
                                    "adjacency list from edge input, BFS, DFS, connected components, shortest path in unweighted graph"),
                            adv("dsa-heaps", "Heaps and priority queues",
                                    "k largest elements, merge k sorted lists idea, running median"))),

            new Subject("aptitude", "Aptitude & Reasoning", "The first filter in almost every campus drive.",
                    "Most companies screen freshers with an aptitude test before any technical round.", true,
                    List.of(), List.of("aptitude", "reasoning", "quantitative", "logical", "verbal"),
                    List.of(
                            basic("apt-numbers", "Number system, HCF and LCM",
                                    "divisibility, remainders, HCF, LCM, unit digit"),
                            basic("apt-simplification", "Simplification, BODMAS and approximation",
                                    "BODMAS, fractions and decimals, surds and indices, square and cube roots, approximation"),
                            basic("apt-percentages", "Percentages, profit and loss",
                                    "percentage change, successive change, cost price, selling price, discount"),
                            basic("apt-ratio", "Ratio, proportion and averages",
                                    "ratios, mixtures, ages, averages"),
                            basic("apt-partnership", "Partnership, mixtures and alligation",
                                    "partnership profit sharing, alligation rule, mixture replacement problems"),
                            basic("apt-time-work", "Time and work, time speed distance",
                                    "work rates, pipes and cisterns, relative speed, trains, boats"),
                            mid("apt-interest", "Simple and compound interest",
                                    "simple interest, compound interest, difference between them"),
                            mid("apt-algebra", "Algebra, progressions and logarithms",
                                    "linear and quadratic equations, inequalities, arithmetic and geometric progressions, logarithms"),
                            mid("apt-geometry", "Geometry and mensuration",
                                    "angles, triangles, circles, area and perimeter, volume and surface area of cube, cuboid, cylinder, cone, sphere"),
                            mid("apt-permutation", "Permutations, combinations and probability",
                                    "counting, arrangements, selections, basic probability"),
                            mid("apt-clocks-calendars", "Clocks and calendars",
                                    "angle between clock hands, clocks gaining or losing time, odd days, finding the day of the week"),
                            mid("apt-series", "Number and letter series",
                                    "missing number, odd one out, letter patterns"),
                            mid("apt-analogy", "Analogy and classification",
                                    "word, number and letter analogies, odd one out, grouping by a common rule"),
                            mid("apt-coding-decoding", "Coding-decoding and blood relations",
                                    "letter shifts, symbol coding, family trees"),
                            mid("apt-direction-ranking", "Direction sense, ranking and order",
                                    "directions and shortest distance, left and right turns, rank from top and bottom, ordering by height or age"),
                            mid("apt-syllogism", "Syllogisms and statements",
                                    "all, some and no statements with Venn diagrams, statement and conclusion, statement and assumption"),
                            mid("apt-grammar", "Grammar: error spotting and fill in the blanks",
                                    "subject-verb agreement, tenses, articles, prepositions, spotting the error, cloze test"),
                            adv("apt-puzzles", "Seating arrangement and puzzles",
                                    "linear and circular seating, scheduling puzzles"),
                            adv("apt-data-interpretation", "Data interpretation",
                                    "tables, bar and pie charts, percentage comparisons"),
                            adv("apt-data-sufficiency", "Data sufficiency",
                                    "deciding whether one, both or neither of two statements is enough to answer a question"),
                            adv("apt-critical-reasoning", "Critical reasoning and input-output",
                                    "course of action, cause and effect, inferences, strengthening and weakening arguments, machine input-output steps"),
                            adv("apt-cubes-dice", "Cubes, dice and visual reasoning",
                                    "painted cube cut into smaller cubes, opposite faces of a dice, mirror and water images of words and numbers, counting figures described in words"),
                            adv("apt-verbal", "Verbal ability",
                                    "reading comprehension, sentence correction, synonyms, para jumbles"))),

            new Subject("sql", "SQL & Databases", "Query data and design tables, the way interviews ask.",
                    "Almost every developer, QA and data role asks SQL queries and DBMS basics.", true,
                    List.of(), List.of("sql", "database", "dbms", "mysql", "postgres", "query"),
                    List.of(
                            basic("sql-select", "SELECT, WHERE and ORDER BY",
                                    "selecting columns, filtering, sorting, DISTINCT, LIMIT"),
                            basic("sql-functions", "Aggregate functions and GROUP BY",
                                    "COUNT, SUM, AVG, MIN, MAX, GROUP BY, HAVING"),
                            basic("sql-ddl-dml", "DDL and DML",
                                    "CREATE, ALTER, DROP, INSERT, UPDATE, DELETE, TRUNCATE vs DELETE"),
                            mid("sql-joins", "Joins",
                                    "INNER, LEFT, RIGHT, FULL and SELF joins, reading join results"),
                            mid("sql-subqueries", "Subqueries",
                                    "nested queries, IN, EXISTS, correlated subqueries, second highest salary"),
                            mid("sql-keys", "Keys and constraints",
                                    "primary, foreign, unique keys, NOT NULL, CHECK, referential integrity"),
                            adv("sql-normalization", "Normalization",
                                    "1NF, 2NF, 3NF, BCNF, anomalies"),
                            adv("sql-transactions", "Transactions and indexes",
                                    "ACID, isolation levels, indexes, when an index helps"),
                            adv("sql-window", "Window functions",
                                    "ROW_NUMBER, RANK, DENSE_RANK, PARTITION BY, running totals"))),

            new Subject("cs-core", "CS Fundamentals", "OOP, OS, networks: the theory interviewers ask.",
                    "Technical interviews for freshers always include OOP, OS and networking questions.", true,
                    List.of(), List.of("operating system", "network", "computer science", "fundamentals", "system design", "design pattern"),
                    List.of(
                            basic("cs-oop", "OOP concepts",
                                    "encapsulation, inheritance, polymorphism, abstraction with examples"),
                            basic("cs-number-systems", "Number systems and data representation",
                                    "binary, octal, hex, two's complement, ASCII"),
                            mid("cs-os-process", "Operating systems: processes and threads",
                                    "process vs thread, states, scheduling algorithms, context switch"),
                            mid("cs-os-memory", "Operating systems: memory and deadlock",
                                    "paging, segmentation, virtual memory, deadlock conditions"),
                            mid("cs-networks", "Computer networks basics",
                                    "OSI and TCP/IP layers, TCP vs UDP, IP, DNS, HTTP, ports"),
                            mid("cs-dbms", "DBMS concepts: ACID, indexing and ER models",
                                    "ACID properties, ER diagrams, indexing, SQL vs NoSQL, CAP basics"),
                            adv("cs-sdlc", "SDLC, Agile and testing basics",
                                    "waterfall vs agile, scrum, unit vs integration testing"),
                            adv("cs-system-basics", "Basics of system design",
                                    "client-server, REST APIs, caching, load balancing, scaling"),
                            adv("cs-solid", "SOLID principles and design patterns",
                                    "the five SOLID principles, singleton, factory, builder, observer, MVC"))),

            new Subject("web", "HTML, CSS & Web", "Build real pages: HTML, CSS, the DOM and how the web works.",
                    "The first thing every frontend and full-stack interview checks: can you build and style a page.", false,
                    List.of(), List.of("html", "css", "web development", "web basics", "web design", "dom", "bootstrap", "tailwind"),
                    List.of(
                            basic("web-html", "HTML structure and semantic tags",
                                    "document structure, headings, lists, links, forms, semantic elements"),
                            basic("web-css", "CSS selectors and the box model",
                                    "selectors, specificity, box model, units, colours"),
                            basic("web-forms", "HTML forms and input validation",
                                    "form, input types, labels, select, textarea, required, pattern, submitting"),
                            basic("web-tables-media", "Tables, images, audio and video",
                                    "table structure, img with alt, figure, audio, video, iframe"),
                            basic("web-css-text", "Colours, fonts, text and backgrounds",
                                    "colour formats, font-family, web fonts, text properties, backgrounds, gradients"),
                            mid("web-layout", "Flexbox, grid and responsive design",
                                    "flexbox, CSS grid, media queries, mobile-first"),
                            mid("web-http", "How the web works: HTTP and browsers",
                                    "request-response, methods, status codes, cookies, rendering"),
                            mid("web-positioning", "Display, position and z-index",
                                    "display block/inline/none, position static/relative/absolute/fixed/sticky, z-index, overflow"),
                            mid("web-dom", "JavaScript in the page: the DOM and events",
                                    "querySelector, changing text and styles, creating elements, addEventListener, forms"),
                            mid("web-css-advanced", "CSS variables, transitions and animations",
                                    "custom properties, pseudo-classes and elements, transitions, keyframes, transforms"),
                            adv("web-accessibility", "Accessibility and performance basics",
                                    "alt text, ARIA basics, contrast, lazy loading, caching"),
                            adv("web-storage-fetch", "Fetch API, JSON and browser storage",
                                    "fetch with async/await, JSON, localStorage, sessionStorage, cookies"),
                            adv("web-frameworks", "Bootstrap and Tailwind CSS",
                                    "grid system, utility classes, components, when to use a CSS framework"),
                            adv("web-security", "Web security basics: HTTPS, CORS, XSS and CSRF",
                                    "HTTPS, same-origin policy, CORS, XSS, CSRF, storing tokens safely"))),

            new Subject("typescript", "TypeScript", "JavaScript with types, as used in modern React and Node projects.",
                    "Most new React and Node codebases use TypeScript; listed in many full-stack job posts.", false,
                    List.of(), List.of("typescript", "ts"),
                    List.of(
                            basic("ts-basics", "TypeScript basics: types and type inference",
                                    "why TypeScript, primitive types, arrays, tuples, any vs unknown, inference, tsc"),
                            basic("ts-functions", "Typing functions",
                                    "parameter and return types, optional and default parameters, void, never"),
                            mid("ts-interfaces", "Interfaces and type aliases",
                                    "object types, interface vs type, optional and readonly properties, extending"),
                            mid("ts-unions", "Union types, literal types and narrowing",
                                    "union and intersection types, literal types, typeof/in narrowing, discriminated unions"),
                            mid("ts-classes", "Classes, enums and modules",
                                    "access modifiers, abstract classes, enums, import and export"),
                            adv("ts-generics", "Generics",
                                    "generic functions, interfaces and constraints, keyof"),
                            adv("ts-utility", "Utility types",
                                    "Partial, Required, Pick, Omit, Record, ReturnType"),
                            adv("ts-react", "TypeScript with React",
                                    "typing props and state, event types, typing hooks, typing API responses"))),

            new Subject("react", "React.js", "Build modern user interfaces with components and hooks.",
                    "The most asked frontend library in fresher full-stack and frontend roles.", false,
                    List.of(), List.of("react", "reactjs", "react.js", "jsx", "hooks", "redux", "frontend", "front end", "next.js"),
                    List.of(
                            basic("react-intro", "React introduction: JSX and your first component",
                                    "what React is, virtual DOM, creating an app with Vite, JSX rules, rendering"),
                            basic("react-components", "Components and props",
                                    "function components, props, children, composition, reusable components"),
                            basic("react-state", "State with useState",
                                    "useState, updating state, state vs props, immutable updates of arrays and objects"),
                            basic("react-events", "Handling events",
                                    "onClick, onChange, passing arguments, event object, preventDefault"),
                            basic("react-lists", "Conditional rendering and lists",
                                    "&& and ternary rendering, map to render lists, keys and why they matter"),
                            mid("react-forms", "Forms and controlled components",
                                    "controlled inputs, multiple inputs, validation, submitting a form"),
                            mid("react-effects", "useEffect and fetching data",
                                    "side effects, dependency array, cleanup, fetching from an API, loading and error states"),
                            mid("react-lifting", "Lifting state up and the Context API",
                                    "sharing state between components, prop drilling, createContext, useContext"),
                            mid("react-router", "React Router: pages and navigation",
                                    "BrowserRouter, Routes, Route, Link, useNavigate, URL params, nested routes"),
                            mid("react-styling", "Styling React apps",
                                    "className, CSS modules, inline styles, Tailwind in React"),
                            adv("react-hooks", "More hooks: useRef, useMemo, useCallback, useReducer",
                                    "refs and DOM access, memoisation, avoiding re-renders, reducers"),
                            adv("react-custom-hooks", "Custom hooks",
                                    "extracting logic into hooks, rules of hooks, a useFetch hook"),
                            adv("react-redux", "State management with Redux Toolkit",
                                    "store, slices, actions, useSelector, useDispatch, when to use Redux"),
                            adv("react-performance", "Performance and how React renders",
                                    "reconciliation, React.memo, lazy loading and Suspense, code splitting"),
                            adv("react-testing", "Testing React components",
                                    "Jest, React Testing Library, rendering, queries, user events"))),

            new Subject("node", "Node.js & Express", "Build REST APIs and servers in JavaScript.",
                    "The backend half of MERN/MEAN full-stack roles: APIs, auth and databases.", false,
                    List.of(), List.of("node", "nodejs", "node.js", "express", "expressjs", "backend", "back end", "rest api", "api", "mern"),
                    List.of(
                            basic("node-intro", "Node.js introduction and modules",
                                    "what Node is, running scripts, CommonJS vs ES modules, built-in modules"),
                            basic("node-npm", "npm and package.json",
                                    "npm init, installing packages, dependencies vs devDependencies, scripts, semver"),
                            basic("node-async", "The event loop and asynchronous code",
                                    "single thread, event loop, callbacks, promises, async/await in Node"),
                            basic("node-fs", "Files, paths and environment variables",
                                    "fs promises, path, process.env, dotenv"),
                            mid("node-express", "Express basics: your first server",
                                    "creating an app, routes, req and res, JSON responses, nodemon"),
                            mid("node-routing", "Routing, params and middleware",
                                    "route params, query strings, express.Router, middleware order, express.json"),
                            mid("node-rest", "Building a REST API (CRUD)",
                                    "REST principles, HTTP methods and status codes, CRUD endpoints, Postman"),
                            mid("node-errors", "Validation and error handling",
                                    "validating input, error middleware, async errors, consistent error responses"),
                            adv("node-db", "Connecting a database: MongoDB and SQL",
                                    "Mongoose models, CRUD with a database, connecting to MySQL/PostgreSQL"),
                            adv("node-auth", "Authentication with JWT and bcrypt",
                                    "hashing passwords, login, JWT tokens, protecting routes, roles"),
                            adv("node-security", "Security, CORS and file uploads",
                                    "CORS, helmet, rate limiting, multer uploads"),
                            adv("node-deploy", "Structuring and deploying a Node app",
                                    "MVC folder structure, config, logging, deploying to a cloud host"))),

            new Subject("spring", "Spring Boot", "Build Java REST APIs the way companies do.",
                    "The backend of Java full-stack roles, the most common fresher developer track in service companies.", false,
                    List.of(), List.of("spring", "spring boot", "springboot", "hibernate", "jpa", "microservice", "java full stack"),
                    List.of(
                            basic("spring-intro", "Spring Boot introduction and project setup",
                                    "what Spring Boot is, Spring Initializr, starters, project structure, running the app"),
                            basic("spring-di", "Dependency injection and beans",
                                    "IoC container, @Component, @Service, @Repository, constructor injection, bean scopes"),
                            basic("spring-rest", "REST controllers",
                                    "@RestController, @GetMapping/@PostMapping, @PathVariable, @RequestParam, @RequestBody, ResponseEntity"),
                            mid("spring-config", "Configuration and profiles",
                                    "application.properties/yml, @Value, profiles, environment-specific config"),
                            mid("spring-jpa", "Spring Data JPA and Hibernate",
                                    "@Entity, @Id, repositories, derived queries, @Query, transactions"),
                            mid("spring-relations", "Entity relationships",
                                    "@OneToMany, @ManyToOne, @ManyToMany, lazy vs eager loading, the N+1 problem"),
                            mid("spring-validation", "Validation, DTOs and exception handling",
                                    "DTOs, @Valid, bean validation, @ControllerAdvice, @ExceptionHandler"),
                            adv("spring-security", "Spring Security and JWT",
                                    "authentication vs authorisation, password encoding, JWT filter, role-based access"),
                            adv("spring-testing", "Testing with JUnit and Mockito",
                                    "unit tests, mocking, @SpringBootTest, @WebMvcTest"),
                            adv("spring-microservices", "Microservices basics",
                                    "monolith vs microservices, REST between services, API gateway, service discovery"))),

            new Subject("mongodb", "MongoDB", "The NoSQL database of the MERN stack.",
                    "Used in most Node.js projects; asked in MERN full-stack interviews alongside SQL.", false,
                    List.of(), List.of("mongodb", "mongo", "nosql", "mongoose"),
                    List.of(
                            basic("mongo-intro", "NoSQL and MongoDB basics",
                                    "documents, collections, BSON, SQL vs NoSQL, when to choose MongoDB"),
                            basic("mongo-crud", "CRUD operations",
                                    "insertOne/Many, find, updateOne/Many, deleteOne/Many, projections"),
                            mid("mongo-queries", "Query and update operators",
                                    "$gt, $in, $and/$or, $regex, $set, $push, $inc, sorting and pagination"),
                            mid("mongo-mongoose", "Mongoose schemas and models",
                                    "schemas, validation, models, populate, middleware"),
                            adv("mongo-aggregation", "The aggregation pipeline",
                                    "$match, $group, $project, $sort, $lookup"),
                            adv("mongo-design", "Indexes and schema design",
                                    "indexes, embedding vs referencing, one-to-many design, performance"))),

            new Subject("git", "Git & GitHub", "Version control every team uses daily.",
                    "Asked in almost every developer interview and used from your first day at work.", false,
                    List.of(), List.of("git", "github", "version control", "gitlab"),
                    List.of(
                            basic("git-intro", "Version control and your first repository",
                                    "why version control, git init, git status, git add, git commit, git log"),
                            basic("git-branches", "Branching and merging",
                                    "git branch, git switch/checkout, git merge, fast-forward vs merge commit"),
                            basic("git-remote", "GitHub and remote repositories",
                                    "git clone, remote, push, pull, fetch, README, .gitignore"),
                            mid("git-conflicts", "Merge conflicts",
                                    "why conflicts happen, reading conflict markers, resolving and committing"),
                            mid("git-collaboration", "Pull requests and team workflow",
                                    "forks, feature branches, pull requests, code review, good commit messages"),
                            adv("git-undo", "Undoing changes: reset, revert, stash and rebase",
                                    "git restore, reset (soft/mixed/hard), revert, stash, rebase vs merge"))),

            new Subject("devops", "Deployment & DevOps Basics", "Linux, Docker, CI/CD and the cloud.",
                    "Full-stack roles expect you to run and ship your app, not only write it.", false,
                    List.of(), List.of("devops", "linux", "docker", "kubernetes", "aws", "cloud", "ci/cd", "deployment", "shell"),
                    List.of(
                            basic("devops-linux", "Linux command line basics",
                                    "files and directories, ls/cd/cp/mv/rm, permissions, grep, processes"),
                            basic("devops-deploy", "How a web app is deployed",
                                    "frontend build, backend server, environment variables, domains, DNS, HTTPS"),
                            mid("devops-docker", "Docker basics",
                                    "images vs containers, Dockerfile, docker run, ports, volumes, docker compose"),
                            mid("devops-cicd", "CI/CD pipelines",
                                    "continuous integration, automated tests, GitHub Actions, continuous deployment"),
                            adv("devops-cloud", "Cloud basics: AWS essentials",
                                    "EC2, S3, RDS, IAM, regions, deploying a full-stack app to the cloud"),
                            adv("devops-monitoring", "Logs, monitoring and Kubernetes overview",
                                    "logging, metrics, health checks, scaling, what Kubernetes does"))),

            new Subject("hr", "Communication & HR Interview", "Introduce yourself, answer HR questions and get the offer.",
                    "Every hiring process ends with HR and managerial rounds; many candidates who pass the tech rounds are rejected here.", false,
                    List.of(), List.of("communication", "soft skill", "hr", "behavioral", "behavioural", "presentation", "interview skill", "managerial", "english"),
                    List.of(
                            basic("hr-self-intro", "Tell me about yourself",
                                    "structuring a self-introduction, education, projects, skills, goals, what to avoid"),
                            basic("hr-communication", "Clear spoken communication",
                                    "speaking clearly, structuring answers, active listening, confidence, body language"),
                            basic("hr-common", "Common HR questions",
                                    "strengths and weaknesses, why this company, where you see yourself, why should we hire you"),
                            mid("hr-projects", "Explaining your projects",
                                    "problem, your role, tech stack, challenges, results; the STAR method"),
                            mid("hr-email", "Professional emails and workplace writing",
                                    "email structure, tone, follow-ups, leave and status emails"),
                            mid("hr-gd", "Group discussions",
                                    "starting, adding points, handling disagreement, summarising, what evaluators look for"),
                            adv("hr-behavioral", "Behavioural and situational questions",
                                    "teamwork, conflict, failure, deadlines, answering with STAR"),
                            adv("hr-offer", "Salary, relocation and offer discussions",
                                    "notice period, relocation, shifts, bond questions, accepting an offer politely"))));

    private PracticeCatalog() {
    }

    public static Optional<Subject> subject(String key) {
        if (key == null) {
            return Optional.empty();
        }
        String k = key.trim().toLowerCase(Locale.ROOT);
        return SUBJECTS.stream().filter(s -> s.key().equals(k)).findFirst();
    }
}
