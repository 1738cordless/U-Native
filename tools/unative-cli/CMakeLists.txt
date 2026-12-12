add_executable(unative-cli
    main.cpp
)

target_link_libraries(unative-cli PRIVATE
    unative_core
)
