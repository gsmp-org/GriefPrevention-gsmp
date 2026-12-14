package dev.gsmp.countries.economy;

import dev.gsmp.countries.territory.Failure;

import java.util.Optional;

/** One country change that is paid for (or paid out). All three methods run on the main thread. */
public interface Operation
{
    /** Validates and reserves land. Return a failure to reject before any money moves. */
    Optional<Failure> begin();

    /** Applies the change in memory and queues persistence. May throw: the money is then returned. */
    void apply();

    /** Always called last, once: release the reservation. */
    void end();
}
