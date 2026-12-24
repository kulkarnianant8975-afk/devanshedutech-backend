#!/usr/bin/env python3
"""Builds the coding practice catalogue.

Every problem is written once here with a Python reference solution. The expected output of
each test is produced by running that reference, so a test can never disagree with its own
answer. The result is src/main/resources/portal-practice/coding.json, which the application
reads. Run:  python3 tools/practice/build_catalogue.py
"""
import json, os, subprocess, sys, random

OUT = os.path.join(os.path.dirname(__file__), '..', '..', 'src', 'main', 'resources', 'portal-practice', 'coding.json')
random.seed(20261224)

STAGES = [
    ("Basics: input, output and decisions", "Read values, do simple arithmetic and choose between cases."),
    ("Loops", "Repeat work a number of times and build up an answer."),
    ("Arrays and strings", "Work with many values at once, and with text."),
    ("Problem solving", "Combine what you know. Some of these need a faster idea than the obvious one."),
]
POINTS = {"Easy": 10, "Medium": 20, "Hard": 30}
P = []

def problem(stage, key, title, difficulty, statement, input_format, output_format, constraints, solution, samples, hidden, explain=None, hint=None):
    """samples: list of (input, explanation or None) shown to the student. hidden: list of (group, input)."""
    P.append(dict(stage=stage, key=key, title=title, difficulty=difficulty, statement=statement.strip(), inputFormat=input_format.strip(),
                  outputFormat=output_format.strip(), constraints=constraints.strip(), solution=solution.strip() + "\n",
                  samples=samples, hidden=hidden, explain=explain, hint=hint))

def nums(n, lo, hi):
    return " ".join(str(random.randint(lo, hi)) for _ in range(n))

# ------------------------------------------------------------------ stage 1
problem(1, "hello-name", "Say hello", "Easy",
    "Read a person's name and greet them.",
    "One line with a name. The name can have more than one word.",
    "Print Hello, followed by the name and an exclamation mark, exactly like the example.",
    "The name has 1 to 50 characters.",
    "name = input().strip()\nprint('Hello, ' + name + '!')",
    [("Asha\n", None), ("Ravi Kumar\n", "The whole line is the name, including the space.")],
    [("Correctness", "X\n"), ("Correctness", "Parbhani\n"), ("Edge cases", "A P J Abdul Kalam\n")],
    hint="Read the whole line, not just the first word.")

problem(1, "add-two", "Add two numbers", "Easy",
    "Read two whole numbers and print their sum.",
    "One line with two whole numbers a and b separated by a space.",
    "Print a + b.",
    "-1,000,000 <= a, b <= 1,000,000",
    "a, b = map(int, input().split())\nprint(a + b)",
    [("3 4\n", "3 + 4 = 7"), ("-5 2\n", None)],
    [("Correctness", "0 0\n"), ("Correctness", "1000000 1000000\n"), ("Edge cases", "-1000000 -1000000\n"), ("Edge cases", "-7 7\n")])

problem(1, "even-odd", "Even or odd", "Easy",
    "Read a whole number and say whether it is even or odd.",
    "One whole number n.",
    "Print Even if n is divisible by 2, otherwise print Odd.",
    "0 <= n <= 1,000,000,000",
    "n = int(input())\nprint('Even' if n % 2 == 0 else 'Odd')",
    [("8\n", None), ("15\n", None)],
    [("Correctness", "1\n"), ("Correctness", "1000000000\n"), ("Edge cases", "0\n"), ("Edge cases", "999999999\n")],
    hint="The remainder after dividing by 2 tells you.")

problem(1, "largest-of-three", "Largest of three", "Easy",
    "Read three whole numbers and print the largest of them.",
    "One line with three whole numbers separated by spaces.",
    "Print the largest of the three.",
    "-1,000,000 <= each number <= 1,000,000",
    "a, b, c = map(int, input().split())\nprint(max(a, b, c))",
    [("4 9 2\n", None), ("7 7 3\n", "Two of them are equal and largest.")],
    [("Correctness", "1 2 3\n"), ("Correctness", "3 2 1\n"), ("Edge cases", "5 5 5\n"), ("Edge cases", "-3 -1 -2\n"), ("Edge cases", "-1000000 0 1000000\n")])

problem(1, "rectangle", "Area and perimeter", "Easy",
    "Read the length and breadth of a rectangle and print its area and its perimeter.",
    "One line with two whole numbers: length and breadth.",
    "Print the area on the first line and the perimeter on the second line.",
    "1 <= length, breadth <= 10,000",
    "l, b = map(int, input().split())\nprint(l * b)\nprint(2 * (l + b))",
    [("5 3\n", "Area 5 x 3 = 15, perimeter 2 x (5 + 3) = 16."), ("10 10\n", None)],
    [("Correctness", "1 1\n"), ("Correctness", "12 7\n"), ("Edge cases", "10000 10000\n"), ("Edge cases", "1 10000\n")])

problem(1, "leap-year", "Leap year", "Easy",
    "Read a year and say whether it is a leap year. A year is a leap year if it is divisible by 4, except that century years (ending in 00) must be divisible by 400.",
    "One whole number: the year.",
    "Print Leap year or Not a leap year.",
    "1 <= year <= 9999",
    "y = int(input())\nprint('Leap year' if (y % 4 == 0 and y % 100 != 0) or y % 400 == 0 else 'Not a leap year')",
    [("2024\n", None), ("1900\n", "1900 is divisible by 4 but it is a century year not divisible by 400.")],
    [("Correctness", "2023\n"), ("Correctness", "2000\n"), ("Edge cases", "2100\n"), ("Edge cases", "2400\n"), ("Edge cases", "4\n"), ("Edge cases", "1\n")],
    hint="Check the century rule before the simple divisible-by-4 rule.")

problem(1, "grade", "Marks to grade", "Easy",
    "Read a student's marks out of 100 and print the grade: A for 90 or more, B for 75 to 89, C for 60 to 74, D for 40 to 59, and F below 40.",
    "One whole number: the marks.",
    "Print one letter: A, B, C, D or F.",
    "0 <= marks <= 100",
    "m = int(input())\nprint('A' if m >= 90 else 'B' if m >= 75 else 'C' if m >= 60 else 'D' if m >= 40 else 'F')",
    [("82\n", None), ("39\n", None)],
    [("Correctness", "95\n"), ("Correctness", "61\n"), ("Edge cases", "90\n"), ("Edge cases", "75\n"), ("Edge cases", "60\n"), ("Edge cases", "40\n"), ("Edge cases", "0\n"), ("Edge cases", "100\n"), ("Edge cases", "89\n")])

problem(1, "split-seconds", "Hours, minutes, seconds", "Easy",
    "Read a number of seconds and split it into hours, minutes and seconds.",
    "One whole number: the total seconds.",
    "Print three numbers on one line separated by spaces: hours, minutes and seconds. Minutes and seconds are always below 60.",
    "0 <= seconds <= 1,000,000",
    "s = int(input())\nprint(s // 3600, (s % 3600) // 60, s % 60)",
    [("3661\n", "3661 seconds is 1 hour, 1 minute and 1 second."), ("59\n", None)],
    [("Correctness", "7200\n"), ("Correctness", "86399\n"), ("Edge cases", "0\n"), ("Edge cases", "60\n"), ("Edge cases", "1000000\n")],
    hint="Whole-number division gives the hours; the remainder is what is left over.")

# ------------------------------------------------------------------ stage 2
problem(2, "sum-to-n", "Sum from 1 to n", "Easy",
    "Read a whole number n and print 1 + 2 + ... + n.",
    "One whole number n.",
    "Print the sum.",
    "1 <= n <= 10,000",
    "n = int(input())\nprint(sum(range(1, n + 1)))",
    [("4\n", "1 + 2 + 3 + 4 = 10"), ("1\n", None)],
    [("Correctness", "10\n"), ("Correctness", "100\n"), ("Edge cases", "10000\n"), ("Edge cases", "2\n")])

problem(2, "factorial", "Factorial", "Medium",
    "Read a whole number n and print n factorial: 1 x 2 x ... x n. The factorial of 0 is 1.",
    "One whole number n.",
    "Print n factorial.",
    "0 <= n <= 20. The answer can be larger than a normal 32-bit number: use long long in C and C++, and long in Java.",
    "n = int(input())\nf = 1\nfor i in range(2, n + 1):\n    f *= i\nprint(f)",
    [("5\n", "1 x 2 x 3 x 4 x 5 = 120"), ("0\n", None)],
    [("Correctness", "1\n"), ("Correctness", "10\n"), ("Edge cases", "13\n"), ("Edge cases", "20\n")],
    hint="If your answer goes wrong from 13 upwards, the number no longer fits in a 32-bit int.")

problem(2, "times-table", "Multiplication table", "Easy",
    "Read a whole number n and print its multiplication table from 1 to 10.",
    "One whole number n.",
    "Print 10 lines. Line i is: n x i = result",
    "1 <= n <= 1,000",
    "n = int(input())\nfor i in range(1, 11):\n    print(n, 'x', i, '=', n * i)",
    [("7\n", None)],
    [("Correctness", "1\n"), ("Correctness", "12\n"), ("Edge cases", "1000\n")])

problem(2, "digit-sum", "Sum of digits", "Easy",
    "Read a whole number and print the sum of its digits.",
    "One whole number n.",
    "Print the sum of the digits of n.",
    "0 <= n <= 1,000,000,000",
    "n = int(input())\ns = 0\nwhile n > 0:\n    s += n % 10\n    n //= 10\nprint(s)",
    [("472\n", "4 + 7 + 2 = 13"), ("9\n", None)],
    [("Correctness", "1000000000\n"), ("Correctness", "999999999\n"), ("Edge cases", "0\n"), ("Edge cases", "10\n")])

problem(2, "reverse-number", "Reverse a number", "Easy",
    "Read a whole number and print it with its digits in reverse order. Do not print leading zeros.",
    "One whole number n.",
    "Print the reversed number.",
    "1 <= n <= 1,000,000,000",
    "n = int(input())\nr = 0\nwhile n > 0:\n    r = r * 10 + n % 10\n    n //= 10\nprint(r)",
    [("1234\n", None), ("1200\n", "Reversing gives 0021, which is printed as 21.")],
    [("Correctness", "5\n"), ("Correctness", "987654321\n"), ("Edge cases", "1000000000\n"), ("Edge cases", "10\n")])

problem(2, "is-prime", "Prime or not", "Medium",
    "Read a whole number and say whether it is prime. A prime number is greater than 1 and can be divided only by 1 and itself.",
    "One whole number n.",
    "Print Prime or Not prime.",
    "1 <= n <= 1,000,000,000",
    "n = int(input())\nok = n > 1\ni = 2\nwhile i * i <= n:\n    if n % i == 0:\n        ok = False\n        break\n    i += 1\nprint('Prime' if ok else 'Not prime')",
    [("17\n", None), ("21\n", "21 = 3 x 7")],
    [("Correctness", "2\n"), ("Correctness", "25\n"), ("Edge cases", "1\n"), ("Edge cases", "4\n"), ("Speed", "999999937\n"), ("Speed", "1000000000\n"), ("Speed", "999999999\n")],
    hint="You only need to try divisors up to the square root of n.")

problem(2, "fibonacci", "Fibonacci number", "Medium",
    "The Fibonacci numbers start 1, 1, 2, 3, 5, 8: each one is the sum of the two before it. Read n and print the n-th Fibonacci number.",
    "One whole number n.",
    "Print the n-th Fibonacci number. The 1st and 2nd are both 1.",
    "1 <= n <= 80. The answer can be larger than a 32-bit number: use long long in C and C++, and long in Java.",
    "n = int(input())\na, b = 1, 1\nfor _ in range(n - 2):\n    a, b = b, a + b\nprint(b if n > 1 else 1)",
    [("6\n", "1, 1, 2, 3, 5, 8"), ("1\n", None)],
    [("Correctness", "2\n"), ("Correctness", "10\n"), ("Edge cases", "47\n"), ("Speed", "80\n")],
    hint="Keep only the last two numbers and move them along in a loop.")

problem(2, "gcd", "Greatest common divisor", "Medium",
    "Read two positive whole numbers and print their greatest common divisor: the largest number that divides both.",
    "One line with two whole numbers a and b.",
    "Print the greatest common divisor.",
    "1 <= a, b <= 1,000,000,000",
    "a, b = map(int, input().split())\nwhile b:\n    a, b = b, a % b\nprint(a)",
    [("12 18\n", "6 divides both, and nothing larger does."), ("7 13\n", None)],
    [("Correctness", "100 10\n"), ("Correctness", "17 17\n"), ("Edge cases", "1 1000000000\n"), ("Speed", "999999937 999999929\n"), ("Speed", "1000000000 999999999\n")],
    hint="Trying every number is too slow for large inputs. Replace (a, b) with (b, a mod b) until b is 0.")

# ------------------------------------------------------------------ stage 3
problem(3, "max-min", "Largest and smallest", "Easy",
    "Read a list of whole numbers and print the largest and the smallest.",
    "The first line has n, how many numbers there are. The second line has the n numbers separated by spaces.",
    "Print the largest and the smallest on one line, separated by a space.",
    "1 <= n <= 1,000. Each number is between -1,000,000 and 1,000,000.",
    "n = int(input())\na = list(map(int, input().split()))\nprint(max(a), min(a))",
    [("5\n3 9 -2 7 4\n", None), ("1\n42\n", "With one number, it is both the largest and the smallest.")],
    [("Correctness", "4\n1 2 3 4\n"), ("Correctness", "3\n-5 -9 -1\n"), ("Edge cases", "3\n7 7 7\n"), ("Edge cases", "1000\n" + nums(1000, -1000000, 1000000) + "\n")])

problem(3, "reverse-list", "Reverse a list", "Easy",
    "Read a list of whole numbers and print it in reverse order.",
    "The first line has n. The second line has n numbers separated by spaces.",
    "Print the numbers in reverse order on one line, separated by spaces.",
    "1 <= n <= 1,000",
    "n = int(input())\na = input().split()\nprint(' '.join(reversed(a)))",
    [("4\n1 2 3 4\n", None), ("1\n9\n", None)],
    [("Correctness", "5\n10 20 30 40 50\n"), ("Correctness", "2\n-1 1\n"), ("Edge cases", "1000\n" + nums(1000, -999, 999) + "\n")])

problem(3, "count-vowels", "Count the vowels", "Easy",
    "Read a line of text and count how many vowels it has. The vowels are a, e, i, o and u, in capital or small letters.",
    "One line of text.",
    "Print the number of vowels.",
    "The line has 1 to 1,000 characters.",
    "s = input()\nprint(sum(1 for c in s.lower() if c in 'aeiou'))",
    [("Devansh Edutech\n", "e, a, E, u, e: 5 vowels."), ("Rhythm\n", None)],
    [("Correctness", "programming is fun\n"), ("Correctness", "AEIOU aeiou\n"), ("Edge cases", "x\n"), ("Edge cases", "The quick brown fox jumps over the lazy dog\n")])

problem(3, "palindrome", "Palindrome word", "Easy",
    "A palindrome reads the same forwards and backwards, like level. Read a word and say whether it is a palindrome.",
    "One word in small letters.",
    "Print Yes or No.",
    "The word has 1 to 1,000 letters.",
    "s = input().strip()\nprint('Yes' if s == s[::-1] else 'No')",
    [("level\n", None), ("python\n", None)],
    [("Correctness", "madam\n"), ("Correctness", "abca\n"), ("Edge cases", "a\n"), ("Edge cases", "ab\n"), ("Edge cases", "abba\n"), ("Edge cases", "a" * 499 + "b" + "a" * 500 + "\n")])

problem(3, "second-largest", "Second largest", "Medium",
    "Read a list of whole numbers and print the second largest different value. If every number is the same, there is no second largest.",
    "The first line has n. The second line has n numbers separated by spaces.",
    "Print the second largest different value, or None if there is not one.",
    "2 <= n <= 1,000. Each number is between -1,000,000 and 1,000,000.",
    "n = int(input())\na = sorted(set(map(int, input().split())))\nprint(a[-2] if len(a) > 1 else 'None')",
    [("5\n4 9 9 7 1\n", "The largest is 9. The next different value is 7."), ("3\n5 5 5\n", None)],
    [("Correctness", "2\n1 2\n"), ("Correctness", "6\n10 20 30 40 50 60\n"), ("Edge cases", "4\n-1 -1 -2 -2\n"), ("Edge cases", "5\n3 3 3 3 2\n"), ("Edge cases", "1000\n" + nums(1000, -50, 50) + "\n")],
    hint="The largest value may appear more than once.")

problem(3, "count-value", "How many times", "Easy",
    "Read a list of whole numbers and one more number x. Print how many times x appears in the list.",
    "The first line has n. The second line has n numbers. The third line has x.",
    "Print how many times x appears.",
    "1 <= n <= 1,000",
    "n = int(input())\na = input().split()\nx = input().strip()\nprint(sum(1 for v in a if v == x))",
    [("6\n3 5 3 8 3 1\n3\n", None), ("3\n1 2 3\n9\n", None)],
    [("Correctness", "1\n7\n7\n"), ("Correctness", "5\n-1 -1 2 -1 0\n-1\n"), ("Edge cases", "4\n10 100 1 0\n1\n"), ("Edge cases", "1000\n" + nums(1000, 1, 5) + "\n4\n")])

problem(3, "sort-list", "Sort a list", "Medium",
    "Read a list of whole numbers and print it sorted from smallest to largest.",
    "The first line has n. The second line has n numbers separated by spaces.",
    "Print the sorted numbers on one line, separated by spaces.",
    "1 <= n <= 1,000. Each number is between -1,000,000 and 1,000,000.",
    "n = int(input())\na = sorted(map(int, input().split()))\nprint(' '.join(map(str, a)))",
    [("5\n4 1 3 5 2\n", None), ("3\n2 2 1\n", None)],
    [("Correctness", "1\n5\n"), ("Correctness", "4\n-3 7 0 -8\n"), ("Edge cases", "6\n9 8 7 6 5 4\n"), ("Edge cases", "1000\n" + nums(1000, -1000000, 1000000) + "\n")])

problem(3, "unique-in-order", "Remove the repeats", "Medium",
    "Read a list of whole numbers and print it with repeats removed. Keep the first time each number appears, in the original order.",
    "The first line has n. The second line has n numbers separated by spaces.",
    "Print the numbers that remain on one line, separated by spaces.",
    "1 <= n <= 1,000. Each number is between 0 and 1,000.",
    "n = int(input())\nseen, out = set(), []\nfor v in input().split():\n    if v not in seen:\n        seen.add(v)\n        out.append(v)\nprint(' '.join(out))",
    [("7\n3 1 3 2 1 4 2\n", "3, 1, 2 and 4 in the order they first appear."), ("3\n5 5 5\n", None)],
    [("Correctness", "4\n1 2 3 4\n"), ("Correctness", "6\n0 0 1 1 0 1\n"), ("Edge cases", "1\n8\n"), ("Edge cases", "1000\n" + nums(1000, 0, 30) + "\n")],
    hint="Remember which numbers you have already printed.")

# ------------------------------------------------------------------ stage 4
problem(4, "anagram", "Anagrams", "Medium",
    "Two words are anagrams if one can be made by rearranging the letters of the other, like listen and silent. Read two words and say whether they are anagrams.",
    "Two lines, each with one word in small letters.",
    "Print Yes or No.",
    "Each word has 1 to 1,000 letters.",
    "a = input().strip()\nb = input().strip()\nprint('Yes' if sorted(a) == sorted(b) else 'No')",
    [("listen\nsilent\n", None), ("apple\npale\n", None)],
    [("Correctness", "abc\ncab\n"), ("Correctness", "aab\nabb\n"), ("Edge cases", "a\na\n"), ("Edge cases", "a\nb\n"), ("Edge cases", "abcd\nabc\n"), ("Edge cases", "z" * 500 + "y" * 500 + "\n" + "y" * 500 + "z" * 500 + "\n")],
    hint="Count how many times each letter appears in each word.")

problem(4, "pair-sum", "Two numbers that add up", "Medium",
    "Read a list of whole numbers and a target. Say whether two numbers at different positions in the list add up to the target.",
    "The first line has n. The second line has n numbers. The third line has the target.",
    "Print Yes or No.",
    "2 <= n <= 1,000. Each number and the target are between -1,000,000 and 1,000,000.",
    "n = int(input())\na = list(map(int, input().split()))\nt = int(input())\nseen = set()\nok = False\nfor v in a:\n    if t - v in seen:\n        ok = True\n        break\n    seen.add(v)\nprint('Yes' if ok else 'No')",
    [("5\n2 7 11 15 1\n9\n", "2 + 7 = 9"), ("3\n1 2 3\n7\n", None)],
    [("Correctness", "2\n5 5\n10\n"), ("Correctness", "4\n1 5 9 13\n14\n"), ("Edge cases", "3\n4 1 2\n8\n"), ("Edge cases", "2\n-3 3\n0\n"), ("Edge cases", "1000\n" + " ".join(str(i * 2) for i in range(1000)) + "\n3995\n"), ("Edge cases", "1000\n" + " ".join(str(i * 2) for i in range(1000)) + "\n3994\n")],
    hint="The same position cannot be used twice: one 4 does not make 8.")

problem(4, "binary-search", "Find it fast", "Medium",
    "Read a list of different whole numbers sorted from smallest to largest, and a number x. Print the position of x in the list, counting from 1, or -1 if it is not there.",
    "The first line has n. The second line has the n sorted numbers. The third line has x.",
    "Print the position of x, or -1.",
    "1 <= n <= 20,000. Each number is between -1,000,000,000 and 1,000,000,000.",
    "n = int(input())\na = list(map(int, input().split()))\nx = int(input())\nlo, hi, ans = 0, n - 1, -1\nwhile lo <= hi:\n    mid = (lo + hi) // 2\n    if a[mid] == x:\n        ans = mid + 1\n        break\n    if a[mid] < x:\n        lo = mid + 1\n    else:\n        hi = mid - 1\nprint(ans)",
    [("5\n1 3 5 7 9\n7\n", "7 is the 4th number."), ("4\n2 4 6 8\n5\n", None)],
    [("Correctness", "1\n5\n5\n"), ("Correctness", "1\n5\n6\n"), ("Edge cases", "6\n-9 -4 0 3 8 12\n-9\n"), ("Edge cases", "6\n-9 -4 0 3 8 12\n12\n"),
     ("Speed", "20000\n" + " ".join(str(i * 3 - 30000) for i in range(20000)) + "\n29997\n"), ("Speed", "20000\n" + " ".join(str(i * 3 - 30000) for i in range(20000)) + "\n1\n")],
    hint="Look at the middle number, then throw away the half that cannot contain x.")

problem(4, "balanced-brackets", "Balanced brackets", "Hard",
    "Read a line made only of the brackets ( ) [ ] { }. It is balanced if every opening bracket is closed by the same kind of bracket, in the right order.",
    "One line of brackets.",
    "Print Balanced or Not balanced.",
    "The line has 1 to 10,000 brackets.",
    "s = input().strip()\npairs = {')': '(', ']': '[', '}': '{'}\nstack = []\nok = True\nfor c in s:\n    if c in '([{':\n        stack.append(c)\n    elif not stack or stack.pop() != pairs[c]:\n        ok = False\n        break\nprint('Balanced' if ok and not stack else 'Not balanced')",
    [("{[()]}\n", None), ("([)]\n", "The square bracket closes before the round one inside it.")],
    [("Correctness", "()[]{}\n"), ("Correctness", "((\n"), ("Edge cases", ")\n"), ("Edge cases", "(]\n"), ("Edge cases", "())\n"), ("Edge cases", "(" * 5000 + ")" * 5000 + "\n"), ("Edge cases", "[" * 5000 + ")" * 5000 + "\n")],
    hint="Keep the opening brackets you have seen. Each closing bracket must match the most recent one.")

problem(4, "longest-word", "Longest word", "Medium",
    "Read a sentence and print its longest word. If two words are equally long, print the one that comes first.",
    "One line with words separated by single spaces. Words contain letters only.",
    "Print the longest word.",
    "The line has 1 to 1,000 characters.",
    "words = input().split()\nbest = words[0]\nfor w in words:\n    if len(w) > len(best):\n        best = w\nprint(best)",
    [("I love programming in Python\n", None), ("cat dog\n", "Both have 3 letters, so the first one is printed.")],
    [("Correctness", "one\n"), ("Correctness", "a bb ccc dddd\n"), ("Edge cases", "dddd ccc bb a\n"), ("Edge cases", "same size word list\n")])

problem(4, "diagonal-sum", "Sum of the diagonals", "Medium",
    "Read a square table of whole numbers and print the sum of the numbers on its two diagonals. When the table has a middle cell, count that cell only once.",
    "The first line has n. The next n lines each have n numbers separated by spaces.",
    "Print the sum.",
    "1 <= n <= 100. Each number is between -1,000 and 1,000.",
    "n = int(input())\nm = [list(map(int, input().split())) for _ in range(n)]\ns = 0\nfor i in range(n):\n    s += m[i][i]\n    if i != n - 1 - i:\n        s += m[i][n - 1 - i]\nprint(s)",
    [("3\n1 2 3\n4 5 6\n7 8 9\n", "1 + 5 + 9 and 3 + 7; the middle 5 is counted once: 25."), ("2\n1 2\n3 4\n", None)],
    [("Correctness", "1\n7\n"), ("Correctness", "4\n1 0 0 2\n0 3 4 0\n0 5 6 0\n7 0 0 8\n"), ("Edge cases", "3\n-1 0 -1\n0 -5 0\n-1 0 -1\n"),
     ("Edge cases", "100\n" + "\n".join(nums(100, -1000, 1000) for _ in range(100)) + "\n")])

problem(4, "prime-factors", "Prime factors", "Hard",
    "Read a whole number and print its prime factors from smallest to largest. A factor that divides the number more than once is printed that many times.",
    "One whole number n.",
    "Print the prime factors on one line, separated by spaces.",
    "2 <= n <= 1,000,000,000",
    "n = int(input())\nout = []\nd = 2\nwhile d * d <= n:\n    while n % d == 0:\n        out.append(d)\n        n //= d\n    d += 1\nif n > 1:\n    out.append(n)\nprint(' '.join(map(str, out)))",
    [("60\n", "60 = 2 x 2 x 3 x 5"), ("13\n", "13 is prime, so it is its own only factor.")],
    [("Correctness", "2\n"), ("Correctness", "1024\n"), ("Edge cases", "49\n"), ("Edge cases", "1000000000\n"), ("Speed", "999999937\n"), ("Speed", "998244353\n")],
    hint="Divide out each factor completely before moving on, and stop trying once d x d is more than what is left.")

problem(4, "missing-number", "The missing number", "Medium",
    "The numbers from 1 to n were written down, but one was left out. Read the numbers that were written and print the one that is missing.",
    "The first line has n. The second line has n - 1 different numbers between 1 and n, in any order.",
    "Print the missing number.",
    "2 <= n <= 20,000. The total can be larger than you expect if you multiply first: use long long in C and C++, and long in Java.",
    "n = int(input())\na = list(map(int, input().split()))\nprint(n * (n + 1) // 2 - sum(a))",
    [("5\n1 2 4 5\n", None), ("2\n2\n", None)],
    [("Correctness", "3\n3 1\n"), ("Correctness", "4\n1 2 3\n"), ("Edge cases", "2\n1\n"),
     ("Speed", "20000\n" + " ".join(str(i) for i in random.sample([x for x in range(1, 20001) if x != 13519], 19999)) + "\n")],
    hint="Compare the sum you expect, n x (n + 1) / 2, with the sum you got.")

# ------------------------------------------------------------------ build
def run(solution, stdin):
    r = subprocess.run([sys.executable, '-I', '-c', solution], input=stdin.encode(), capture_output=True, timeout=20)
    if r.returncode != 0:
        raise SystemExit("reference failed:\n" + solution + "\non input:\n" + stdin[:200] + "\n" + r.stderr.decode()[:400])
    return r.stdout.decode()

problems, keys = [], set()
for p in P:
    assert p["key"] not in keys, p["key"]
    keys.add(p["key"])
    tests, samples = [], []
    for i, (stdin, note) in enumerate(p["samples"]):
        out = run(p["solution"], stdin)
        samples.append({"input": stdin.rstrip("\n"), "output": out.rstrip("\n"), "explanation": note})
        tests.append({"id": f"s{i + 1}", "input": stdin, "expected": out, "weight": 1.0, "visible": True, "group": None})
    for i, (group, stdin) in enumerate(p["hidden"]):
        tests.append({"id": f"h{i + 1}", "input": stdin, "expected": run(p["solution"], stdin), "weight": 1.0, "visible": False, "group": group})
    prompt = p["statement"] + "\n\nInput\n" + p["inputFormat"] + "\n\nOutput\n" + p["outputFormat"]
    problems.append({"key": p["key"], "stage": p["stage"], "title": p["title"], "difficulty": p["difficulty"], "points": POINTS[p["difficulty"]],
                     "prompt": prompt, "constraints": p["constraints"], "samples": samples, "tests": tests,
                     "reference": p["solution"], "hint": p["hint"], "explanation": p["explain"]})

catalogue = {"stages": [{"number": i + 1, "title": t, "about": a} for i, (t, a) in enumerate(STAGES)], "problems": problems}
os.makedirs(os.path.dirname(OUT), exist_ok=True)
with open(OUT, "w", encoding="utf-8") as f:
    json.dump(catalogue, f, ensure_ascii=False, indent=1)
per = {s: sum(1 for p in problems if p["stage"] == s) for s in range(1, 5)}
print("problems:", len(problems), "per stage:", per, "tests:", sum(len(p["tests"]) for p in problems), "bytes:", os.path.getsize(OUT))
