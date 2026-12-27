cmake_minimum_required(VERSION 3.22.1)

project(ptyterminal)

add_library(ptyterminal SHARED pty_terminal.cpp)

target_link_libraries(ptyterminal log)
