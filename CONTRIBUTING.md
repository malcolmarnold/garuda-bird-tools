# Contributing to Garuda Bird Tools

Thank you for your interest in contributing! This document provides guidelines for contributing to the project.

## Getting Started

1. Fork the repository
2. Clone your fork: `git clone https://github.com/YOUR-USERNAME/garuda-bird-tools.git`
3. Create a feature branch: `git checkout -b feature/your-feature-name`
4. Make your changes
5. Run tests: `mvn test`
6. Commit your changes: `git commit -am 'Add some feature'`
7. Push to your fork: `git push origin feature/your-feature-name`
8. Create a Pull Request

## Development Setup

### Prerequisites
- Java 17 or higher
- Maven 3.6 or higher

### Building
```bash
mvn clean package
```

### Running Tests
```bash
mvn test
```

## Code Style

- Follow standard Java naming conventions
- Use 4 spaces for indentation (no tabs)
- Keep line length under 120 characters
- Write unit tests for new functionality

## Commit Messages

- Use clear, descriptive commit messages
- Start with a verb in imperative mood (e.g., "Add", "Fix", "Update")
- Keep first line under 72 characters
- Add detailed explanation in body if needed

Example:
```
Add support for Oracle database dialect

- Implement Oracle-specific SQL generation
- Add tests for Oracle DDL output
- Update documentation with Oracle examples
```

## Pull Request Process

1. Ensure all tests pass
2. Update README.md if adding new features
3. Add tests for bug fixes or new features
4. Update CHANGELOG.md (if present)
5. Request review from maintainers

## Reporting Issues

When reporting issues, please include:
- Java version (`java -version`)
- Maven version (`mvn -version`)
- Steps to reproduce
- Expected vs actual behavior
- Relevant error messages or stack traces

## Questions?

Feel free to open an issue for questions or discussions about the project.
